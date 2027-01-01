package com.contentaiops.platform.application.distribution;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.port.out.asset.AssetVersionRepository;
import com.contentaiops.platform.application.port.out.distribution.DistributionRepository;
import com.contentaiops.platform.application.port.out.planning.PlanningRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.domain.asset.AssetVersion;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.distribution.ChannelReceipt;
import com.contentaiops.platform.domain.distribution.ReceiptStatus;
import com.contentaiops.platform.domain.distribution.Release;
import com.contentaiops.platform.domain.distribution.ReleaseItem;
import com.contentaiops.platform.domain.distribution.ReleaseRevision;
import com.contentaiops.platform.domain.distribution.ReleaseStatus;
import com.contentaiops.platform.domain.planning.PlanStatus;
import com.contentaiops.platform.domain.planning.PreparationPlan;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 编排清单创建、修订、锁定、回执及开放关闭。 */
@Service
public class ReleaseApplicationService {
    /** 每份清单最多包含的资产版本数。 */
    private static final int MAX_RELEASE_ITEMS = 100;
    /** 只在首次开放时按批读取成员，控制单次查询和写入规模。 */
    private static final int TARGET_BATCH = 200;

    private final DistributionRepository distribution;
    private final PlanningRepository planning;
    private final WorkspaceRepository workspaces;
    private final AssetVersionRepository versions;
    private final ReleaseLookup lookup;
    private final ReleaseEligibility eligibility;
    private final ReleaseQueryService queries;
    private final WorkspaceAccessService access;
    private final AuditService audit;
    private final Clock clock;

    /** 注入编排清单创建、修订、锁定、回执及开放关闭所需的协作对象。 */
    public ReleaseApplicationService(
            DistributionRepository distribution,
            PlanningRepository planning,
            WorkspaceRepository workspaces,
            AssetVersionRepository versions,
            ReleaseLookup lookup,
            ReleaseEligibility eligibility,
            ReleaseQueryService queries,
            WorkspaceAccessService access,
            AuditService audit,
            Clock clock) {
        this.distribution = distribution;
        this.planning = planning;
        this.workspaces = workspaces;
        this.versions = versions;
        this.lookup = lookup;
        this.eligibility = eligibility;
        this.queries = queries;
        this.access = access;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * 基于内容准备计划创建发布清单初始修订；同一幂等键重复提交相同内容时返回已有清单。
     *
     * @param workspaceId 工作空间 ID
     * @param planId 内容准备计划 ID
     * @param title 发布清单标题
     * @param itemCommands 待锁定的资产与版本对列表，最多 100 项
     * @param openFrom 开放领取开始时间
     * @param openUntil 开放领取结束时间，须晚于开始时间且不晚于计划使用窗口结束
     * @param timezone 展示时区，为空时沿用计划时区
     * @param note 备注
     * @param requestKey 幂等键，不能为空
     * @param actorId 当前操作人 ID，需具备发布清单管理权限
     * @param request 请求元数据
     * @return 新建或幂等命中的发布清单详情
     */
    @Transactional
    public ReleaseDetail create(
            UUID workspaceId,
            UUID planId,
            String title,
            List<ReleaseItemCommand> itemCommands,
            OffsetDateTime openFrom,
            OffsetDateTime openUntil,
            String timezone,
            String note,
            UUID requestKey,
            UUID actorId,
            RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.RELEASE_MANAGE, request);
        workspaces.lockQualification(workspaceId);
        planning.lockPlan(workspaceId, planId);
        requireRequestKey(requestKey, "发布清单");
        Release existing = distribution
                .findReleaseByRequest(workspaceId, actorId, requestKey)
                .orElse(null);
        PreparationPlan plan = requirePlan(workspaceId, planId);
        String resolvedTimezone = timezone == null || timezone.isBlank() ? plan.timezone() : timezone;
        if (existing != null) {
            // 幂等命中时校验请求内容一致，禁止同一幂等键被复用于不同的发布清单
            if (!sameReleaseRequest(
                    existing, planId, title, itemCommands, openFrom, openUntil, resolvedTimezone, note)) {
                throw new ApplicationExceptions.Conflict("同一幂等键不能用于不同的发布清单");
            }
            return queries.detail(existing, actorId, request);
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        // 校验计划状态、开放时间窗口及全部内容项版本的可发布资格
        validateRelease(workspaceId, plan, itemCommands, openFrom, openUntil, now);
        Release release = Release.create(workspaceId, planId, requestKey, actorId, now);
        ReleaseRevision revision =
                revision(release, 1, title, plan, openFrom, openUntil, resolvedTimezone, note, actorId, now);
        distribution.createRelease(release);
        distribution.createRevision(revision);
        distribution.createItems(items(workspaceId, revision.id(), itemCommands, now));
        record(workspaceId, actorId, AuditAction.RELEASE_CREATE, release.id(), request);
        return queries.detail(release, actorId, request);
    }

    /**
     * 为草稿状态的发布清单追加新修订，生成新的修订号并重新写入内容项。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID
     * @param expectedVersion 乐观锁版本号，须与当前清单一致
     * @param title 新修订标题
     * @param itemCommands 新修订锁定的资产与版本对列表
     * @param openFrom 开放领取开始时间
     * @param openUntil 开放领取结束时间
     * @param timezone 展示时区，为空时沿用计划时区
     * @param note 备注
     * @param actorId 当前操作人 ID，需具备发布清单管理权限
     * @param request 请求元数据
     * @return 修订后的发布清单详情
     */
    @Transactional
    public ReleaseDetail revise(
            UUID workspaceId,
            UUID releaseId,
            long expectedVersion,
            String title,
            List<ReleaseItemCommand> itemCommands,
            OffsetDateTime openFrom,
            OffsetDateTime openUntil,
            String timezone,
            String note,
            UUID actorId,
            RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.RELEASE_MANAGE, request);
        workspaces.lockQualification(workspaceId);
        distribution.lockRelease(workspaceId, releaseId);
        Release current = lookup.requireExpectedRelease(workspaceId, releaseId, expectedVersion);
        // 仅草稿状态允许追加修订，保证已锁定清单的渠道回执和领取内容稳定
        if (current.status() != ReleaseStatus.DRAFT) {
            throw new ApplicationExceptions.Conflict("只有草稿发布清单可以追加修订；已锁定清单请新建清单");
        }
        PreparationPlan plan = requirePlan(workspaceId, current.planId());
        OffsetDateTime now = OffsetDateTime.now(clock);
        // 按计划与最新时限校验待锁定版本资格
        validateRelease(workspaceId, plan, itemCommands, openFrom, openUntil, now);
        Release revised = current.revise(actorId, now);
        ReleaseRevision revision = revision(
                revised,
                revised.currentRevisionNo(),
                title,
                plan,
                openFrom,
                openUntil,
                timezone == null || timezone.isBlank() ? plan.timezone() : timezone,
                note,
                actorId,
                now);
        distribution.updateRelease(revised);
        distribution.createRevision(revision);
        distribution.createItems(items(workspaceId, revision.id(), itemCommands, now));
        record(workspaceId, actorId, AuditAction.RELEASE_UPDATE, revised.id(), request);
        return queries.detail(revised, actorId, request);
    }

    /**
     * 将草稿发布清单锁定为不可再修订的版本，锁定前要求至少包含一个内容项。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID
     * @param expectedVersion 乐观锁版本号
     * @param actorId 当前操作人 ID，需具备发布清单控制权限
     * @param request 请求元数据
     * @return 锁定后的发布清单详情
     */
    @Transactional
    public ReleaseDetail lock(
            UUID workspaceId, UUID releaseId, long expectedVersion, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.RELEASE_CONTROL, request);
        workspaces.lockQualification(workspaceId);
        distribution.lockRelease(workspaceId, releaseId);
        Release current = lookup.requireExpectedRelease(workspaceId, releaseId, expectedVersion);
        List<ReleaseItem> currentItems = lookup.currentItems(current);
        // 空清单无法生成有意义的渠道回执，锁定前拦截
        if (currentItems.isEmpty()) {
            throw new ApplicationExceptions.Conflict("发布清单至少需要一个锁定版本才能锁定");
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        Release locked = current.lock(actorId, now);
        distribution.updateRelease(locked);
        record(workspaceId, actorId, AuditAction.RELEASE_LOCK, locked.id(), request);
        return queries.detail(locked, actorId, request);
    }

    /** 资格锁下与开放状态同时提交，名单只供统计，不参与领取授权。 */
    private void captureTargets(ReleaseRevision revision, OffsetDateTime now) {
        UUID workspace = revision.workspaceId();
        distribution.startTargets(workspace, revision.id(), now);
        for (long offset = 0; ; offset += TARGET_BATCH) {
            var members = workspaces.findAudienceMembers(workspace, revision.audience(), offset, TARGET_BATCH);
            var ids = members.stream()
                    .filter(member ->
                            workspace.equals(member.workspaceId()) && member.expectedRecipient(revision.audience()))
                    .map(member -> member.userId())
                    .toList();
            if (!ids.isEmpty()) distribution.addTargets(workspace, revision.id(), ids);
            if (members.size() < TARGET_BATCH) break;
        }
        distribution.captureUnits(workspace, revision.id());
    }

    /**
     * 为已锁定发布清单的内容项录入人工渠道回执；同一幂等键重复提交相同内容时返回已有回执。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID
     * @param releaseItemId 发布清单内容项 ID
     * @param targetIdentity 外部渠道目标标识
     * @param entryUrl 外部渠道入口链接
     * @param evidence 人工核验证据说明
     * @param status 人工核验结论，仅支持 VERIFIED 或 REJECTED
     * @param note 备注
     * @param requestKey 幂等键，不能为空
     * @param actorId 当前操作人 ID，需具备发布清单控制权限
     * @param request 请求元数据
     * @return 新建或幂等命中的渠道回执
     */
    @Transactional
    public ChannelReceipt recordReceipt(
            UUID workspaceId,
            UUID releaseId,
            UUID releaseItemId,
            String targetIdentity,
            String entryUrl,
            String evidence,
            ReceiptStatus status,
            String note,
            UUID requestKey,
            UUID actorId,
            RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.RELEASE_CONTROL, request);
        requireRequestKey(requestKey, "渠道回执");
        ChannelReceipt existing = distribution
                .findReceiptByRequest(workspaceId, actorId, requestKey)
                .orElse(null);
        if (existing != null) {
            // 幂等命中时校验回执内容一致
            if (!sameReceiptRequest(
                    existing, releaseId, releaseItemId, targetIdentity, entryUrl, evidence, status, note)) {
                throw new ApplicationExceptions.Conflict("同一幂等键不能用于不同的渠道回执");
            }
            return existing;
        }
        // 先锁定工作空间资格与发布清单行，避免与开放、关闭、撤回等状态变更并发交叉
        workspaces.lockQualification(workspaceId);
        distribution.lockRelease(workspaceId, releaseId);
        Release release = lookup.requireRelease(workspaceId, releaseId);
        // 回执只允许在锁定后、开放前录入，开放后不允许补录或变更核验结论
        if (release.status() != ReleaseStatus.LOCKED) {
            throw new ApplicationExceptions.Conflict("只有已锁定且尚未开放的发布清单可以录入渠道回执");
        }
        ReleaseRevision revision = lookup.currentRevision(release);
        ReleaseItem item = distribution
                .findItem(workspaceId, revision.id(), releaseItemId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound("发布清单内容项不存在"));
        OffsetDateTime now = OffsetDateTime.now(clock);
        ChannelReceipt receipt = ChannelReceipt.create(
                workspaceId,
                release.id(),
                revision.id(),
                item.id(),
                item.assetVersionId(),
                targetIdentity,
                entryUrl,
                evidence,
                status,
                actorId,
                note,
                requestKey,
                now);
        distribution.createReceipt(receipt);
        record(workspaceId, actorId, AuditAction.RECEIPT_RECORD, release.id(), request);
        return receipt;
    }

    /**
     * 将已锁定发布清单开放给目标受众领取，开放前校验时间窗口、内容项版本资格和已核验回执。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID
     * @param expectedVersion 乐观锁版本号
     * @param actorId 当前操作人 ID，需具备发布清单控制权限
     * @param request 请求元数据
     * @return 开放后的发布清单详情
     */
    @Transactional
    public ReleaseDetail open(
            UUID workspaceId, UUID releaseId, long expectedVersion, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.RELEASE_CONTROL, request);
        workspaces.lockQualification(workspaceId);
        access.require(workspaceId, actorId, WorkspacePermission.RELEASE_CONTROL, request);
        Release preliminary = lookup.requireRelease(workspaceId, releaseId);
        planning.lockPlan(workspaceId, preliminary.planId());
        distribution.lockRelease(workspaceId, releaseId);
        Release current = lookup.requireExpectedRelease(workspaceId, releaseId, expectedVersion);
        OffsetDateTime now = OffsetDateTime.now(clock);
        List<String> blockers = queries.openBlockers(current, now, actorId, request, true);
        // 任一内容项缺少最新已核验回执或版本资格失效时拒绝开放，并汇总全部阻断原因
        if (!blockers.isEmpty()) {
            throw new ApplicationExceptions.Conflict("发布清单暂不能开放：" + String.join("；", blockers));
        }
        Release opened = current.open(actorId, now);
        captureTargets(lookup.currentRevision(current), now);
        distribution.updateRelease(opened);
        record(workspaceId, actorId, AuditAction.RELEASE_OPEN, opened.id(), request);
        return queries.detail(opened, actorId, request);
    }

    /**
     * 关闭已开放的发布清单，关闭后内容使用者不能再新增领取。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID
     * @param expectedVersion 乐观锁版本号
     * @param actorId 当前操作人 ID，需具备发布清单控制权限
     * @param request 请求元数据
     * @return 关闭后的发布清单详情
     */
    @Transactional
    public ReleaseDetail close(
            UUID workspaceId, UUID releaseId, long expectedVersion, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.RELEASE_CONTROL, request);
        // 锁定工作空间资格与发布清单行，与领取写入串行化
        workspaces.lockQualification(workspaceId);
        distribution.lockRelease(workspaceId, releaseId);
        Release current = lookup.requireExpectedRelease(workspaceId, releaseId, expectedVersion);
        Release closed = current.close(actorId, OffsetDateTime.now(clock));
        distribution.updateRelease(closed);
        record(workspaceId, actorId, AuditAction.RELEASE_CLOSE, closed.id(), request);
        return queries.detail(closed, actorId, request);
    }

    /**
     * 校验发布清单创建或修订时的计划状态、开放时间窗口、内容项范围及版本资格。
     *
     * @param workspaceId 工作空间 ID
     * @param plan 关联的内容准备计划
     * @param commands 待锁定的资产与版本对列表
     * @param openFrom 开放领取开始时间
     * @param openUntil 开放领取结束时间
     * @param now 当前时间
     */
    private void validateRelease(
            UUID workspaceId,
            PreparationPlan plan,
            List<ReleaseItemCommand> commands,
            OffsetDateTime openFrom,
            OffsetDateTime openUntil,
            OffsetDateTime now) {
        // 只有已启用的计划才能创建或修订发布清单
        if (plan.status() != PlanStatus.ACTIVE) {
            throw new ApplicationExceptions.Conflict("只有已启用计划可以创建发布清单");
        }
        // 内容项数量限制在 1 至 100 之间，避免单清单过大
        if (commands == null || commands.isEmpty() || commands.size() > MAX_RELEASE_ITEMS) {
            throw new ApplicationExceptions.BadRequest("发布清单必须包含 1 至 100 个具体资产版本");
        }
        // 开放窗口统一转换为 UTC 后比较，并要求结束时间晚于开始时间
        OffsetDateTime normalizedFrom = utc(openFrom, "开放开始时间");
        OffsetDateTime normalizedUntil = utc(openUntil, "开放结束时间");
        if (!normalizedFrom.isBefore(normalizedUntil)) {
            throw new ApplicationExceptions.BadRequest("开放结束时间必须晚于开始时间");
        }
        // 开放窗口不得超出计划使用窗口
        if (normalizedUntil.isAfter(plan.useUntil())) {
            throw new ApplicationExceptions.BadRequest("开放结束时间不得晚于计划使用窗口结束时间");
        }
        if (normalizedFrom.isAfter(plan.useUntil())) {
            throw new ApplicationExceptions.BadRequest("开放开始时间不得晚于计划使用窗口结束");
        }
        if (!plan.useUntil().isAfter(now)) {
            throw new ApplicationExceptions.Conflict("计划使用窗口已经结束，不能创建发布清单");
        }
        Set<UUID> seen = new LinkedHashSet<>();
        for (ReleaseItemCommand command : commands) {
            // 逐项校验资产和版本必填、版本不重复以及版本可发布资格
            if (command == null || command.assetId() == null || command.versionId() == null) {
                throw new ApplicationExceptions.BadRequest("发布清单内容项必须同时提供资产和版本 ID");
            }
            if (!seen.add(command.versionId())) {
                throw new ApplicationExceptions.BadRequest("同一发布清单不能重复锁定相同版本");
            }
            eligibility.requireEligible(workspaceId, command, plan);
        }
    }

    /**
     * 基于发布清单与计划生成新的修订记录，继承计划的用途、受众、渠道、地域和使用窗口。
     *
     * @param release 所属发布清单
     * @param revisionNo 修订号
     * @param title 修订标题
     * @param plan 关联的内容准备计划
     * @param openFrom 开放领取开始时间
     * @param openUntil 开放领取结束时间
     * @param timezone 展示时区
     * @param note 备注
     * @param actorId 创建人 ID
     * @param now 创建时间
     * @return 新建的发布清单修订
     */
    private ReleaseRevision revision(
            Release release,
            int revisionNo,
            String title,
            PreparationPlan plan,
            OffsetDateTime openFrom,
            OffsetDateTime openUntil,
            String timezone,
            String note,
            UUID actorId,
            OffsetDateTime now) {
        return new ReleaseRevision(
                UUID.randomUUID(),
                release.workspaceId(),
                release.id(),
                revisionNo,
                title,
                plan.purpose(),
                plan.audience(),
                plan.channel(),
                plan.region(),
                timezone,
                plan.useFrom(),
                plan.useUntil(),
                openFrom,
                openUntil,
                note,
                actorId,
                now);
    }

    /**
     * 根据资产与版本对生成发布清单内容项，并快照版本标题和内容类型编码。
     *
     * @param workspaceId 工作空间 ID
     * @param revisionId 所属修订 ID
     * @param commands 资产与版本对列表
     * @param now 创建时间
     * @return 发布清单内容项列表
     */
    private List<ReleaseItem> items(
            UUID workspaceId, UUID revisionId, List<ReleaseItemCommand> commands, OffsetDateTime now) {
        List<ReleaseItem> result = new ArrayList<>();
        for (ReleaseItemCommand command : commands) {
            // 生成内容项时快照版本标题与类型，避免后续版本元数据变化影响清单展示
            AssetVersion version = versions.find(workspaceId, command.assetId(), command.versionId())
                    .orElseThrow(() -> new ApplicationExceptions.NotFound("发布清单版本不存在"));
            result.add(new ReleaseItem(
                    UUID.randomUUID(),
                    version.workspaceId(),
                    revisionId,
                    command.assetId(),
                    command.versionId(),
                    version.content().title(),
                    version.content().typeCode(),
                    now));
        }
        return result;
    }

    /**
     * 按工作空间和计划 ID 获取内容准备计划，不存在时抛出未找到异常。
     *
     * @param workspaceId 工作空间 ID
     * @param planId 内容准备计划 ID
     * @return 内容准备计划
     */
    private PreparationPlan requirePlan(UUID workspaceId, UUID planId) {
        return planning.findPlan(workspaceId, planId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound("内容准备计划不存在"));
    }

    /**
     * 比较幂等重放请求与已有发布清单当前修订的内容是否一致，用于幂等键复用校验。
     *
     * @param existing 已存在的发布清单
     * @param planId 请求的计划 ID
     * @param title 请求的标题
     * @param commands 请求的资产与版本对列表
     * @param openFrom 请求的开放开始时间
     * @param openUntil 请求的开放结束时间
     * @param timezone 请求的展示时区
     * @param note 请求的备注
     * @return 请求内容与已有清单修订完全一致时返回 true
     */
    private boolean sameReleaseRequest(
            Release existing,
            UUID planId,
            String title,
            List<ReleaseItemCommand> commands,
            OffsetDateTime openFrom,
            OffsetDateTime openUntil,
            String timezone,
            String note) {
        if (!existing.planId().equals(planId)) return false;
        ReleaseRevision revision = lookup.currentRevision(existing);
        List<ReleaseItem> items = lookup.currentItems(existing);
        List<ReleaseItemCommand> requestedItems = commands == null ? List.of() : commands;
        List<ReleaseItemCommand> existingItems = items.stream()
                .map(item -> new ReleaseItemCommand(item.assetId(), item.assetVersionId()))
                .toList();
        // 对标题、时区、时间、备注按持久化规则归一化后比较，内容项按集合忽略顺序比较
        return revision.title().equals(title == null ? "" : title.trim())
                && revision.timezone().equals(timezone == null ? "" : timezone.trim())
                && revision.openFrom().equals(utcOrNull(openFrom))
                && revision.openUntil().equals(utcOrNull(openUntil))
                && revision.note().equals(note == null ? "" : note.trim())
                && Set.copyOf(existingItems).equals(Set.copyOf(requestedItems));
    }

    /**
     * 比较幂等重放的渠道回执请求与已有回执内容是否一致。
     *
     * @param existing 已存在的渠道回执
     * @param releaseId 发布清单 ID
     * @param releaseItemId 内容项 ID
     * @param targetIdentity 外部渠道目标标识
     * @param entryUrl 外部渠道入口链接
     * @param evidence 人工核验证据说明
     * @param status 人工核验结论
     * @param note 备注
     * @return 各字段均一致时返回 true
     */
    private boolean sameReceiptRequest(
            ChannelReceipt existing,
            UUID releaseId,
            UUID releaseItemId,
            String targetIdentity,
            String entryUrl,
            String evidence,
            ReceiptStatus status,
            String note) {
        return existing.releaseId().equals(releaseId)
                && existing.releaseItemId().equals(releaseItemId)
                && existing.targetIdentity().equals(targetIdentity == null ? "" : targetIdentity.trim())
                && existing.entryUrl().equals(entryUrl == null ? "" : entryUrl.trim())
                && existing.evidence().equals(evidence == null ? "" : evidence.trim())
                && existing.status() == status
                && existing.note().equals(note == null ? "" : note.trim());
    }

    /**
     * 记录以发布清单为对象的成功审计。
     *
     * @param workspaceId 工作空间 ID
     * @param actorId 操作人 ID
     * @param action 审计动作
     * @param objectId 发布清单 ID
     * @param request 请求元数据
     */
    private void record(UUID workspaceId, UUID actorId, AuditAction action, UUID objectId, RequestMetadata request) {
        audit.recordSuccess(AuditContext.actor(workspaceId, actorId, request), action, "Release", objectId);
    }

    /**
     * 校验幂等键不能为空。
     *
     * @param requestKey 幂等键
     * @param label 业务名称，用于拼接错误提示
     */
    private void requireRequestKey(UUID requestKey, String label) {
        if (requestKey == null) throw new ApplicationExceptions.BadRequest(label + "幂等键不能为空");
    }

    /**
     * 将时间统一转换为 UTC 偏移，空值时报参数错误。
     *
     * @param value 待转换时间
     * @param label 字段名称，用于拼接错误提示
     * @return 转换为 UTC 偏移的时间
     */
    private static OffsetDateTime utc(OffsetDateTime value, String label) {
        if (value == null) throw new ApplicationExceptions.BadRequest(label + "不能为空");
        return value.withOffsetSameInstant(ZoneOffset.UTC);
    }

    /**
     * 将可空时间转换为 UTC 偏移，空值保持为空。
     *
     * @param value 待转换时间
     * @return 转换为 UTC 偏移的时间；入参为空时返回 null
     */
    private static OffsetDateTime utcOrNull(OffsetDateTime value) {
        return value == null ? null : value.withOffsetSameInstant(ZoneOffset.UTC);
    }
}
