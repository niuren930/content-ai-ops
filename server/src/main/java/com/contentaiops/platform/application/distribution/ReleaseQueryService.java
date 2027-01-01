package com.contentaiops.platform.application.distribution;

import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.extension.CoverageExtensions;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.pagination.PageResult;
import com.contentaiops.platform.application.port.out.distribution.DistributionRepository;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.domain.distribution.ChannelReceipt;
import com.contentaiops.platform.domain.distribution.ExternalCopyDisposition;
import com.contentaiops.platform.domain.distribution.ReceiptStatus;
import com.contentaiops.platform.domain.distribution.Release;
import com.contentaiops.platform.domain.distribution.ReleaseItem;
import com.contentaiops.platform.domain.distribution.ReleaseRevision;
import com.contentaiops.platform.domain.distribution.ReleaseStatus;
import com.contentaiops.platform.domain.planning.PreparationPlan;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 查询发布清单、开放阻断原因和渠道就绪版本。 */
@Service
public class ReleaseQueryService {
    /** 已启用的行业规则与历史绑定。 */
    private final CoverageExtensions industry;

    private final DistributionRepository distribution;
    private final ReleaseLookup lookup;
    private final ReleaseEligibility eligibility;
    private final WorkspaceAccessService access;
    private final Clock clock;
    private final com.contentaiops.platform.application.port.out.planning.PlanningRepository planning;
    private final com.contentaiops.platform.application.port.out.planning.PlanningCandidateRepository candidates;

    /** 注入查询发布清单、开放阻断原因和渠道就绪版本所需的协作对象。 */
    public ReleaseQueryService(
            DistributionRepository distribution,
            ReleaseLookup lookup,
            ReleaseEligibility eligibility,
            WorkspaceAccessService access,
            Clock clock,
            com.contentaiops.platform.application.port.out.planning.PlanningRepository planning,
            com.contentaiops.platform.application.port.out.planning.PlanningCandidateRepository candidates,
            CoverageExtensions industry) {
        this.industry = industry;
        this.distribution = distribution;
        this.lookup = lookup;
        this.eligibility = eligibility;
        this.access = access;
        this.clock = clock;
        this.planning = planning;
        this.candidates = candidates;
    }

    /**
     * 分页查询指定工作空间下的发布清单，可按状态筛选。
     *
     * @param workspaceId 工作空间 ID
     * @param status 发布清单状态筛选条件，为空时查询全部状态
     * @param page 分页参数
     * @param actorId 当前操作人 ID，需具备发布清单读取权限
     * @param request 请求元数据，用于权限校验审计
     * @return 不含外部副本处置记录的分页发布清单详情
     */
    @Transactional(readOnly = true)
    public PageResult<ReleaseDetail> listReleases(
            UUID workspaceId, ReleaseStatus status, PageRequest page, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.RELEASE_READ, request);
        List<Release> fetched = distribution.listReleases(workspaceId, status, page.offset(), page.fetchSize());
        PageResult<Release> pageResult = PageResult.fromFetched(fetched, page);
        // 列表场景不展开外部副本处置记录，减少查询开销，保持与详情页字段结构一致
        return new PageResult<>(
                pageResult.items().stream()
                        .map(release -> detail(release, false, actorId, request))
                        .toList(),
                pageResult.page(),
                pageResult.size(),
                pageResult.hasMore());
    }

    /**
     * 查询单个发布清单的完整详情，包含当前修订、内容项、渠道回执、外部副本处置及开放前阻断原因。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID
     * @param actorId 当前操作人 ID，需具备发布清单读取权限
     * @param request 请求元数据
     * @return 发布清单完整详情
     */
    @Transactional(readOnly = true)
    public ReleaseDetail detail(UUID workspaceId, UUID releaseId, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.RELEASE_READ, request);
        Release release = lookup.requireRelease(workspaceId, releaseId);
        return detail(release, actorId, request);
    }

    /**
     * 分页查询某发布清单撤回后生成的外部副本处置记录。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID
     * @param page 分页参数
     * @param actorId 当前操作人 ID，需具备发布清单读取权限
     * @param request 请求元数据
     * @return 外部副本处置记录分页结果
     */
    @Transactional(readOnly = true)
    public PageResult<ExternalCopyDisposition> listDispositions(
            UUID workspaceId, UUID releaseId, PageRequest page, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.RELEASE_READ, request);
        lookup.requireRelease(workspaceId, releaseId);
        return PageResult.fromFetched(
                distribution.listDispositions(workspaceId, releaseId, page.offset(), page.fetchSize()), page);
    }

    /** 供覆盖计算读取：仅由本计划当前有效的已核验渠道回执标记就绪版本。 */
    @Transactional(readOnly = true)
    public Set<UUID> readyVersionIds(UUID workspaceId, PreparationPlan plan) {
        Set<UUID> ready = new LinkedHashSet<>();
        OffsetDateTime now = OffsetDateTime.now(clock);
        for (Release release : distribution.listReleasesByPlan(workspaceId, plan.id())) {
            // 仅已锁定或已开放的清单参与就绪计算，草稿和已关闭/失效清单不计入
            if (!Set.of(ReleaseStatus.LOCKED, ReleaseStatus.OPEN).contains(release.status())) continue;
            ReleaseRevision revision = lookup.currentRevision(release);
            // 修订范围必须与当前计划一致且未超过开放领取截止时间
            if (!sameScope(revision, plan) || !now.isBefore(revision.openUntil())) continue;
            List<ReleaseItem> items = lookup.currentItems(release);
            if (items.isEmpty()) continue;
            Map<UUID, ChannelReceipt> latestByItem =
                    latestReceipts(distribution.listReceipts(workspaceId, release.id(), revision.id()));
            // 每个内容项以最新一条回执为准，仅已核验回执标记对应资产版本就绪
            for (ReleaseItem item : items) {
                ChannelReceipt receipt = latestByItem.get(item.id());
                if (receipt != null && receipt.status() == ReceiptStatus.VERIFIED) {
                    ready.add(item.assetVersionId());
                }
            }
        }
        return ready;
    }

    /**
     * 组装发布清单完整详情，包含当前修订、内容项、渠道回执、外部副本处置和开放前阻断原因。
     *
     * @param release 发布清单聚合
     * @return 发布清单完整详情
     */
    ReleaseDetail detail(Release release, UUID actorId, RequestMetadata request) {
        return detail(release, true, actorId, request);
    }

    /** 分页查询不加载外部副本处置记录，单条详情和写入响应保留原有上限。 */
    private ReleaseDetail detail(Release release, boolean includeDispositions, UUID actorId, RequestMetadata request) {
        ReleaseRevision revision = lookup.currentRevision(release);
        List<ReleaseItem> items = distribution.listItems(release.workspaceId(), revision.id());
        List<ChannelReceipt> receipts = distribution.listReceipts(release.workspaceId(), release.id(), revision.id());
        List<ExternalCopyDisposition> dispositions = includeDispositions
                ? distribution.listDispositions(release.workspaceId(), release.id(), 0, 100).stream()
                        .toList()
                : List.of();
        List<String> blockers;
        try {
            blockers = openBlockers(release, OffsetDateTime.now(clock), actorId, request, false);
        } catch (com.contentaiops.platform.application.extension.ExtensionFailure failure) {
            blockers = List.of(failure.getMessage());
        }
        return new ReleaseDetail(release, revision, items, receipts, dispositions, blockers);
    }

    /**
     * 计算已锁定发布清单开放前的阻断原因：开放窗口已结束、内容项缺少最新已核验回执或版本资格失效。
     *
     * @param release 发布清单
     * @param now 当前时间
     * @return 阻断原因列表；非已锁定清单返回空列表
     */
    List<String> openBlockers(
            Release release, OffsetDateTime now, UUID actorId, RequestMetadata request, boolean opening) {
        // 只有已锁定且待开放的清单才需要展示开放阻断原因
        if (release.status() != ReleaseStatus.LOCKED) return List.of();
        ReleaseRevision revision = lookup.currentRevision(release);
        List<String> blockers = new ArrayList<>();
        if (!now.isBefore(revision.openUntil())) blockers.add("领取开放窗口已经结束");
        List<ReleaseItem> items = distribution.listItems(release.workspaceId(), revision.id());
        Map<UUID, ChannelReceipt> latest =
                latestReceipts(distribution.listReceipts(release.workspaceId(), release.id(), revision.id()));
        for (ReleaseItem item : items) {
            // 每个内容项必须存在最新已核验回执，否则不允许开放
            ChannelReceipt receipt = latest.get(item.id());
            if (receipt == null || receipt.status() != ReceiptStatus.VERIFIED) {
                blockers.add("内容项“" + item.title() + "”缺少最新已核验渠道回执");
            }
            // 同时复核版本当前是否仍满足领取资格
            String problem = eligibility.problem(release.workspaceId(), item, revision);
            if (problem != null) blockers.add("内容项“" + item.title() + "”" + problem);
        }
        var plan = planning.findPlan(release.workspaceId(), release.planId())
                .orElseThrow(() ->
                        new com.contentaiops.platform.application.error.ApplicationExceptions.NotFound("发布计划不存在"));
        if (!sameScope(revision, plan)) blockers.add("计划范围已经变更，请重新创建发布清单");
        var snapshots = planning.listSnapshots(release.workspaceId(), plan.id(), false);
        Set<UUID> itemVersions =
                items.stream().map(ReleaseItem::assetVersionId).collect(java.util.stream.Collectors.toSet());
        var selected = candidates.forVersions(release.workspaceId(), itemVersions).stream()
                .filter(candidate -> itemVersions.contains(candidate.versionId()))
                .toList();
        var coverage = industry.calculate(
                plan,
                snapshots,
                selected,
                itemVersions,
                actorId,
                request,
                opening ? "RELEASE_CONTROL" : "RELEASE_PREVIEW",
                now,
                planning.inputEpoch(release.workspaceId()),
                new LinkedHashMap<>());
        if (coverage.summary().requiredRequirementCount() == 0) blockers.add("计划没有必需资料，不能整包开放");
        for (var line : coverage.lines()) {
            if (line.required() && line.missingQuantity() > 0)
                blockers.add("必需资料“" + line.title() + "”缺少 " + line.missingQuantity() + " 份；部分发放须建立独立子计划并记录审批依据");
        }
        if (!industry.permitsBundle(release.workspaceId(), items, coverage)) blockers.add("清单含未被对应行业需求选中的版本，请核对后移除多余项");
        if (opening && blockers.isEmpty()) industry.opened(release.workspaceId(), plan.id(), revision.id());
        return List.copyOf(blockers);
    }

    /**
     * 按内容项归并回执列表，每个内容项保留最先出现的回执（即时间最新的一条）。
     *
     * @param receipts 按时间倒序排列的渠道回执列表
     * @return 内容项 ID 到最新渠道回执的映射
     */
    private Map<UUID, ChannelReceipt> latestReceipts(List<ChannelReceipt> receipts) {
        Map<UUID, ChannelReceipt> latest = new LinkedHashMap<>();
        for (ChannelReceipt receipt : receipts) {
            // 依赖回执列表按时间倒序，首次出现即该内容项最新回执
            latest.putIfAbsent(receipt.releaseItemId(), receipt);
        }
        return latest;
    }

    /**
     * 判断发布清单修订的用途、受众、渠道、地域和使用窗口是否与计划一致。
     *
     * @param revision 发布清单修订
     * @param plan 内容准备计划
     * @return 全部范围字段一致时返回 true
     */
    private boolean sameScope(ReleaseRevision revision, PreparationPlan plan) {
        return revision.purpose().equals(plan.purpose())
                && revision.audience().equals(plan.audience())
                && revision.channel().equals(plan.channel())
                && revision.region().equals(plan.region())
                && revision.useFrom().equals(plan.useFrom())
                && revision.useUntil().equals(plan.useUntil());
    }
}
