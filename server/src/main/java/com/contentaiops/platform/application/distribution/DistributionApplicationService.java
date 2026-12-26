package com.contentaiops.platform.application.distribution;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.file.DownloadedFile;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.pagination.PageResult;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.application.port.out.asset.AssetVersionRepository;
import com.contentaiops.platform.application.port.out.distribution.ContentInvalidationPort;
import com.contentaiops.platform.application.port.out.distribution.DistributionRepository;
import com.contentaiops.platform.application.port.out.file.ContentFileRepository;
import com.contentaiops.platform.application.port.out.file.FileStorage;
import com.contentaiops.platform.application.port.out.planning.PlanningRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.application.workspace.WorkspaceContext;
import com.contentaiops.platform.domain.asset.AssetStatus;
import com.contentaiops.platform.domain.asset.AssetVersion;
import com.contentaiops.platform.domain.asset.LicenseStatus;
import com.contentaiops.platform.domain.asset.VersionStatus;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.distribution.ChannelReceipt;
import com.contentaiops.platform.domain.distribution.Claim;
import com.contentaiops.platform.domain.distribution.ClaimAccessEvent;
import com.contentaiops.platform.domain.distribution.ClaimEventType;
import com.contentaiops.platform.domain.distribution.ClaimStatus;
import com.contentaiops.platform.domain.distribution.ExternalCopyDisposition;
import com.contentaiops.platform.domain.distribution.ExternalCopyStatus;
import com.contentaiops.platform.domain.distribution.ReceiptStatus;
import com.contentaiops.platform.domain.distribution.Release;
import com.contentaiops.platform.domain.distribution.ReleaseItem;
import com.contentaiops.platform.domain.distribution.ReleaseRevision;
import com.contentaiops.platform.domain.distribution.ReleaseStatus;
import com.contentaiops.platform.domain.file.ContentFile;
import com.contentaiops.platform.domain.file.SecurityStatus;
import com.contentaiops.platform.domain.file.UploadStatus;
import com.contentaiops.platform.domain.planning.PlanStatus;
import com.contentaiops.platform.domain.planning.PreparationPlan;
import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import java.io.IOException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 编排发布清单、渠道回执、受控领取、撤回处置和覆盖就绪查询。 */
@Service
public class DistributionApplicationService implements ContentInvalidationPort {
    private static final int MAX_RELEASE_ITEMS = 100;
    private final DistributionRepository distribution;
    private final PlanningRepository planning;
    private final WorkspaceRepository workspaces;
    private final AssetRepository assets;
    private final AssetVersionRepository versions;
    private final ContentFileRepository files;
    private final FileStorage storage;
    private final WorkspaceAccessService access;
    private final AuditService audit;
    private final Clock clock;

    /**
     * 构造发布分发应用服务，注入发布、计划、资产、文件、存储、权限与审计等依赖。
     *
     * @param distribution 发布清单、渠道回执、领取与外部副本处置持久化端口
     * @param planning 内容准备计划仓储
     * @param workspaces 工作空间仓储
     * @param assets 资产仓储
     * @param versions 资产版本仓储
     * @param files 内容文件仓储
     * @param storage 文件对象存储
     * @param access 工作空间权限校验服务
     * @param audit 审计记录服务
     * @param clock 生成业务时间使用的时钟
     */
    public DistributionApplicationService(
            DistributionRepository distribution,
            PlanningRepository planning,
            WorkspaceRepository workspaces,
            AssetRepository assets,
            AssetVersionRepository versions,
            ContentFileRepository files,
            FileStorage storage,
            WorkspaceAccessService access,
            AuditService audit,
            Clock clock) {
        this.distribution = distribution;
        this.planning = planning;
        this.workspaces = workspaces;
        this.assets = assets;
        this.versions = versions;
        this.files = files;
        this.storage = storage;
        this.access = access;
        this.audit = audit;
        this.clock = clock;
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
                pageResult.items().stream().map(this::detailWithoutDispositions).toList(),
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
        Release release = requireRelease(workspaceId, releaseId);
        return detail(release);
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
            return detail(existing);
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
        return detail(release);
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
        Release current = requireExpectedRelease(workspaceId, releaseId, expectedVersion);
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
        return detail(revised);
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
        Release current = requireExpectedRelease(workspaceId, releaseId, expectedVersion);
        List<ReleaseItem> currentItems = currentItems(current);
        // 空清单无法生成有意义的渠道回执，锁定前拦截
        if (currentItems.isEmpty()) {
            throw new ApplicationExceptions.Conflict("发布清单至少需要一个锁定版本才能锁定");
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        Release locked = current.lock(actorId, now);
        distribution.updateRelease(locked);
        record(workspaceId, actorId, AuditAction.RELEASE_LOCK, locked.id(), request);
        return detail(locked);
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
        Release release = requireRelease(workspaceId, releaseId);
        // 回执只允许在锁定后、开放前录入，开放后不允许补录或变更核验结论
        if (release.status() != ReleaseStatus.LOCKED) {
            throw new ApplicationExceptions.Conflict("只有已锁定且尚未开放的发布清单可以录入渠道回执");
        }
        ReleaseRevision revision = currentRevision(release);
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
                status == null ? null : status,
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
        Release current = requireExpectedRelease(workspaceId, releaseId, expectedVersion);
        OffsetDateTime now = OffsetDateTime.now(clock);
        List<String> blockers = openBlockers(current, now);
        // 任一内容项缺少最新已核验回执或版本资格失效时拒绝开放，并汇总全部阻断原因
        if (!blockers.isEmpty()) {
            throw new ApplicationExceptions.Conflict("发布清单暂不能开放：" + String.join("；", blockers));
        }
        Release opened = current.open(actorId, now);
        distribution.updateRelease(opened);
        record(workspaceId, actorId, AuditAction.RELEASE_OPEN, opened.id(), request);
        return detail(opened);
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
        Release current = requireExpectedRelease(workspaceId, releaseId, expectedVersion);
        Release closed = current.close(actorId, OffsetDateTime.now(clock));
        distribution.updateRelease(closed);
        record(workspaceId, actorId, AuditAction.RELEASE_CLOSE, closed.id(), request);
        return detail(closed);
    }

    /**
     * 人工撤回发布清单，同时使关联领取失效，并为已核验的外部副本生成待处置记录。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID
     * @param expectedVersion 乐观锁版本号
     * @param reason 撤回原因，不能为空
     * @param actorId 当前操作人 ID，需具备发布清单控制权限
     * @param request 请求元数据
     * @return 撤回后的发布清单详情
     */
    @Transactional
    public ReleaseDetail invalidateRelease(
            UUID workspaceId,
            UUID releaseId,
            long expectedVersion,
            String reason,
            UUID actorId,
            RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.RELEASE_CONTROL, request);
        requireReason(reason);
        // 锁定工作空间资格与发布清单行，保证撤回联动领取失效与外部副本处置的一致性
        workspaces.lockQualification(workspaceId);
        distribution.lockRelease(workspaceId, releaseId);
        Release current = requireExpectedRelease(workspaceId, releaseId, expectedVersion);
        Release invalidated = invalidateOne(current, reason.trim(), actorId, OffsetDateTime.now(clock));
        record(workspaceId, actorId, AuditAction.RELEASE_INVALIDATE, invalidated.id(), request);
        return detail(invalidated);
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
        requireRelease(workspaceId, releaseId);
        return PageResult.fromFetched(
                distribution.listDispositions(workspaceId, releaseId, page.offset(), page.fetchSize()), page);
    }

    /**
     * 将外部副本处置记录标记为已核验完成；已核验的记录直接返回，保持幂等。
     *
     * @param workspaceId 工作空间 ID
     * @param dispositionId 外部副本处置记录 ID
     * @param expectedVersion 乐观锁版本号，须与处置记录当前版本一致
     * @param note 核验处置说明
     * @param actorId 当前操作人 ID，需具备发布清单控制权限
     * @param request 请求元数据
     * @return 已核验的外部副本处置记录
     */
    @Transactional
    public ExternalCopyDisposition resolveDisposition(
            UUID workspaceId,
            UUID dispositionId,
            long expectedVersion,
            String note,
            UUID actorId,
            RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.RELEASE_CONTROL, request);
        ExternalCopyDisposition current = distribution
                .findDisposition(workspaceId, dispositionId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound("外部副本处置记录不存在"));
        // 乐观锁校验，避免并发核验覆盖他人填写的结果
        if (current.lockVersion() != expectedVersion) {
            throw new ApplicationExceptions.Conflict("外部副本处置已被其他请求修改，请刷新后重试");
        }
        // 已完成核验的记录视为幂等成功，不再重复写入
        if (current.status() == ExternalCopyStatus.VERIFIED) return current;
        ExternalCopyDisposition resolved =
                distribution.updateDisposition(current.verify(note, actorId, OffsetDateTime.now(clock)));
        audit.recordSuccess(
                AuditContext.actor(workspaceId, actorId, request),
                AuditAction.EXTERNAL_COPY_RESOLVE,
                "ExternalCopyDisposition",
                resolved.id());
        return resolved;
    }

    /**
     * 分页查询当前成员受众组可见的开放发布清单目录，不暴露渠道回执和证据信息。
     *
     * @param workspaceId 工作空间 ID
     * @param page 分页参数
     * @param actorId 当前操作人 ID，需具备受控领取读取权限
     * @param request 请求元数据
     * @return 按开放开始时间排序的可见发布清单分页结果
     */
    @Transactional(readOnly = true)
    public PageResult<AvailableReleaseView> availableReleases(
            UUID workspaceId, PageRequest page, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.CLAIM_READ, request);
        Set<String> audiences = context.membership().audienceGroups();
        // 成员不属于任何受众组时，可见目录为空
        if (audiences.isEmpty()) {
            return new PageResult<>(List.of(), page.page(), page.size(), false);
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        int wanted = Math.toIntExact(page.offset() + page.fetchSize());
        Map<UUID, Release> merged = new LinkedHashMap<>();
        // 依次汇总各受众组的可用清单，按清单 ID 去重，避免同一清单被多个受众组重复返回
        for (String audience : audiences) {
            for (Release release : distribution.listAvailableReleases(workspaceId, audience, now, 0, wanted)) {
                merged.putIfAbsent(release.id(), release);
            }
        }
        // 合并后统一按开放开始时间排序并执行分页裁剪
        List<Release> ordered = merged.values().stream()
                .sorted(Comparator.comparing(release -> currentRevision(release).openFrom()))
                .skip(page.offset())
                .limit(page.fetchSize())
                .toList();
        PageResult<Release> pageResult = PageResult.fromFetched(ordered, page);
        return new PageResult<>(
                pageResult.items().stream()
                        .map(release ->
                                new AvailableReleaseView(release, currentRevision(release), currentItems(release)))
                        .toList(),
                pageResult.page(),
                pageResult.size(),
                pageResult.hasMore());
    }

    /**
     * 在开放窗口内为指定发布清单内容项创建受控领取记录，并记录领取事件；支持按幂等键重试。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID
     * @param releaseItemId 发布清单内容项 ID
     * @param requestKey 幂等键，不能为空
     * @param actorId 当前操作人 ID，需具备受控领取使用权限且属于清单受众组
     * @param request 请求元数据
     * @return 领取详情及当前下载可用性
     */
    @Transactional
    public ClaimView claim(
            UUID workspaceId,
            UUID releaseId,
            UUID releaseItemId,
            UUID requestKey,
            UUID actorId,
            RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.CLAIM_USE, request);
        requireRequestKey(requestKey, "受控领取");
        Claim existing = distribution
                .findClaimByRequest(workspaceId, actorId, requestKey)
                .orElse(null);
        if (existing != null) {
            // 幂等命中时要求领取内容一致，防止同一幂等键换取不同内容项
            if (!existing.releaseId().equals(releaseId)
                    || !existing.releaseItemId().equals(releaseItemId)) {
                throw new ApplicationExceptions.Conflict("同一幂等键不能用于不同的领取内容");
            }
            return claimView(existing);
        }
        // 锁定发布清单行，确保领取判定期间清单状态和当前修订不被并发修改
        distribution.lockRelease(workspaceId, releaseId);
        Release release = requireRelease(workspaceId, releaseId);
        ReleaseRevision revision = currentRevision(release);
        // 受众匹配校验失败时记录拒绝审计并返回无权限
        if (!context.membership().belongsToAudience(revision.audience())) {
            denyClaim(workspaceId, actorId, releaseId, "发布清单受众与当前成员受众组不匹配", AuditAction.CLAIM_CREATE, request);
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        // 依次校验发布清单开放状态、领取时间窗口以及内容项版本资格
        if (!release.isAvailable()) throw new ApplicationExceptions.Conflict("发布清单尚未开放或已失效");
        if (!revision.openAt(now)) throw new ApplicationExceptions.Conflict("当前不在发布清单开放领取窗口内");
        ReleaseItem item = distribution
                .findItem(workspaceId, revision.id(), releaseItemId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound("发布清单内容项不存在"));
        String eligibility = eligibilityProblem(workspaceId, item, revision);
        if (eligibility != null) throw new ApplicationExceptions.Conflict("当前版本不能领取：" + eligibility);
        Claim claim = Claim.create(
                workspaceId,
                release.id(),
                revision.id(),
                item.id(),
                item.assetVersionId(),
                revision.audience(),
                actorId,
                requestKey,
                now);
        distribution.createClaim(claim);
        distribution.appendClaimEvent(ClaimAccessEvent.create(
                workspaceId, claim.id(), actorId, ClaimEventType.CLAIMED, null, "在开放窗口内领取锁定版本", now));
        recordObject(workspaceId, actorId, AuditAction.CLAIM_CREATE, "Claim", claim.id(), request);
        return claimView(claim);
    }

    /**
     * 查询单个领取记录详情及最近访问事件，非本人领取需具备管理类角色才可见。
     *
     * @param workspaceId 工作空间 ID
     * @param claimId 领取记录 ID
     * @param actorId 当前操作人 ID，需具备受控领取读取权限
     * @param request 请求元数据
     * @return 领取详情及最近 100 条访问事件
     */
    @Transactional(readOnly = true)
    public ClaimView claimDetail(UUID workspaceId, UUID claimId, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.CLAIM_READ, request);
        Claim claim = requireClaim(workspaceId, claimId);
        requireClaimVisible(context, claim);
        return claimView(claim, distribution.listClaimEvents(workspaceId, claimId, 0, 100));
    }

    /**
     * 记录领取人查看领取内容详情的访问事件，并校验领取当前仍可访问。
     *
     * @param workspaceId 工作空间 ID
     * @param claimId 领取记录 ID
     * @param actorId 当前操作人 ID，必须是该领取的消费者
     * @param request 请求元数据
     * @return 领取详情
     */
    @Transactional
    public ClaimView recordView(UUID workspaceId, UUID claimId, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.CLAIM_USE, request);
        Claim claim = requireClaim(workspaceId, claimId);
        // 非本人领取按不存在处理，避免泄露其他消费者的领取记录
        if (!claim.consumerId().equals(actorId)) {
            throw new ApplicationExceptions.NotFound("领取记录不存在");
        }
        requireClaimAccessible(claim, actorId, request);
        OffsetDateTime now = OffsetDateTime.now(clock);
        // 访问事件用于领取后的追溯与合规审计
        distribution.appendClaimEvent(ClaimAccessEvent.create(
                workspaceId, claim.id(), actorId, ClaimEventType.VIEWED, null, "查看领取内容详情", now));
        recordObject(workspaceId, actorId, AuditAction.CLAIM_ACCESS, "Claim", claim.id(), request);
        return claimView(claim);
    }

    /**
     * 由领取人确认已使用领取内容，记录确认事件；要求领取仍有效且版本为已核验的正式发布版本。
     *
     * @param workspaceId 工作空间 ID
     * @param claimId 领取记录 ID
     * @param note 使用确认备注，为空时使用默认说明
     * @param actorId 当前操作人 ID，必须是该领取的消费者
     * @param request 请求元数据
     * @return 领取详情
     */
    @Transactional
    public ClaimView confirmUse(UUID workspaceId, UUID claimId, String note, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.CLAIM_USE, request);
        Claim claim = requireClaim(workspaceId, claimId);
        // 非本人领取按不存在处理
        if (!claim.consumerId().equals(actorId)) {
            throw new ApplicationExceptions.NotFound("领取记录不存在");
        }
        // 已失效领取不允许再确认使用
        if (claim.status() != ClaimStatus.ACTIVE) {
            throw new ApplicationExceptions.Conflict("已失效领取不能确认使用");
        }
        AssetVersion version = version(workspaceId, claim.assetVersionId())
                .orElseThrow(() -> new ApplicationExceptions.NotFound("领取版本不存在"));
        // 确认使用时再次校验版本仍为许可已核验的正式发布版本
        if (version.status() != VersionStatus.PUBLISHED || version.licenseStatus() != LicenseStatus.VERIFIED) {
            throw new ApplicationExceptions.Conflict("版本已撤回或不再是正式版本，不能确认使用");
        }
        String detail = note == null || note.isBlank() ? "确认已经使用领取内容" : note.trim();
        OffsetDateTime now = OffsetDateTime.now(clock);
        distribution.appendClaimEvent(ClaimAccessEvent.create(
                workspaceId, claim.id(), actorId, ClaimEventType.CONFIRMED_USE, null, detail, now));
        recordObject(workspaceId, actorId, AuditAction.CLAIM_ACCESS, "Claim", claim.id(), request);
        return claimView(claim);
    }

    /**
     * 下载领取内容对应的文件流，下载前校验领取有效性、清单开放状态、版本资格及文件安全扫描结果。
     *
     * @param workspaceId 工作空间 ID
     * @param claimId 领取记录 ID
     * @param fileId 要下载的内容文件 ID，必须属于该领取的资产版本
     * @param actorId 当前操作人 ID，必须是该领取的消费者
     * @param request 请求元数据
     * @return 文件元数据与可读取的内容流
     */
    @Transactional
    public DownloadedFile downloadClaimFile(
            UUID workspaceId, UUID claimId, UUID fileId, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.CLAIM_USE, request);
        Claim claim = requireClaim(workspaceId, claimId);
        // 仅领取人本人可以下载，其他用户按记录不存在处理
        if (!claim.consumerId().equals(actorId)) {
            throw new ApplicationExceptions.NotFound("领取记录不存在");
        }
        // 领取失效后拒绝下载并记录拒绝审计
        if (claim.status() != ClaimStatus.ACTIVE) {
            denyClaim(workspaceId, actorId, claim.releaseId(), "领取记录已失效", AuditAction.CLAIM_ACCESS, request);
        }
        Release release = requireRelease(workspaceId, claim.releaseId());
        ReleaseRevision revision = revisionForClaim(claim, release);
        // 清单未开放、已关闭或已失效时不允许继续下载
        if (!release.isAvailable()) {
            denyClaim(workspaceId, actorId, release.id(), "发布清单未开放、已关闭或已失效", AuditAction.CLAIM_ACCESS, request);
        }
        ReleaseItem item = distribution
                .findItem(workspaceId, revision.id(), claim.releaseItemId())
                .orElseThrow(() -> new ApplicationExceptions.NotFound("发布清单内容项不存在"));
        // 下载时复核版本资格，覆盖撤回、许可失效或文件异常场景
        String eligibility = eligibilityProblem(workspaceId, item, revision);
        if (eligibility != null) {
            denyClaim(workspaceId, actorId, release.id(), eligibility, AuditAction.CLAIM_ACCESS, request);
        }
        AssetVersion version = version(workspaceId, claim.assetVersionId())
                .orElseThrow(() -> new ApplicationExceptions.NotFound("领取版本不存在"));
        // 只允许下载领取版本自身包含的文件
        if (!version.content().fileIds().contains(fileId)) {
            throw new ApplicationExceptions.NotFound("领取版本文件不存在");
        }
        ContentFile file =
                files.findById(workspaceId, fileId).orElseThrow(() -> new ApplicationExceptions.NotFound("文件不存在"));
        // 按安全扫描状态分流：隔离、扫描失败禁止下载，扫描中返回冲突
        if (file.securityStatus() == SecurityStatus.INFECTED) {
            throw new ApplicationExceptions.Forbidden("隔离文件不能下载");
        }
        if (file.securityStatus() == SecurityStatus.SCAN_FAILED) {
            throw new ApplicationExceptions.Forbidden("安全检查失败的文件不能下载");
        }
        if (file.securityStatus() != SecurityStatus.CLEAN) {
            throw new ApplicationExceptions.Conflict("文件仍在安全扫描中");
        }
        try {
            // 打开对象存储流，并在成功打开后记录下载事件与审计
            var stream = storage.open(file.objectKey());
            OffsetDateTime now = OffsetDateTime.now(clock);
            distribution.appendClaimEvent(ClaimAccessEvent.create(
                    workspaceId,
                    claim.id(),
                    actorId,
                    ClaimEventType.DOWNLOADED,
                    file.id(),
                    "下载领取版本文件 " + file.originalName(),
                    now));
            recordObject(workspaceId, actorId, AuditAction.CLAIM_ACCESS, "Claim", claim.id(), request);
            return new DownloadedFile(file, stream);
        } catch (IOException exception) {
            throw new ApplicationExceptions.StorageFailure("文件内容暂时不可读取", exception);
        }
    }

    /**
     * 分页查询领取记录；管理类角色可查看全部，普通消费者仅能查看自己的领取。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID 筛选条件，可为空
     * @param page 分页参数
     * @param actorId 当前操作人 ID，需具备受控领取读取权限
     * @param request 请求元数据
     * @return 领取记录分页结果
     */
    @Transactional(readOnly = true)
    public PageResult<ClaimView> listClaims(
            UUID workspaceId, UUID releaseId, PageRequest page, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.CLAIM_READ, request);
        // 运营、发布、只读角色可查看全部领取记录；其他角色限定为本人消费的领取
        UUID consumerId = isBroadClaimReader(context.membership()) ? null : actorId;
        List<Claim> fetched =
                distribution.listClaims(workspaceId, consumerId, releaseId, page.offset(), page.fetchSize());
        PageResult<Claim> pageResult = PageResult.fromFetched(fetched, page);
        return new PageResult<>(
                pageResult.items().stream().map(this::claimView).toList(),
                pageResult.page(),
                pageResult.size(),
                pageResult.hasMore());
    }

    /**
     * 分页查询指定领取记录的访问事件流水，访问权限与领取记录可见性一致。
     *
     * @param workspaceId 工作空间 ID
     * @param claimId 领取记录 ID
     * @param page 分页参数
     * @param actorId 当前操作人 ID，需具备受控领取读取权限
     * @param request 请求元数据
     * @return 领取访问事件分页结果
     */
    @Transactional(readOnly = true)
    public PageResult<ClaimAccessEvent> claimEvents(
            UUID workspaceId, UUID claimId, PageRequest page, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.CLAIM_READ, request);
        Claim claim = requireClaim(workspaceId, claimId);
        requireClaimVisible(context, claim);
        return PageResult.fromFetched(
                distribution.listClaimEvents(workspaceId, claimId, page.offset(), page.fetchSize()), page);
    }

    /** 供覆盖计算读取：仅由本计划当前有效的已核验渠道回执标记就绪版本。 */
    @Transactional(readOnly = true)
    public Set<UUID> readyVersionIds(UUID workspaceId, PreparationPlan plan) {
        Set<UUID> ready = new LinkedHashSet<>();
        OffsetDateTime now = OffsetDateTime.now(clock);
        for (Release release : distribution.listReleasesByPlan(workspaceId, plan.id())) {
            // 仅已锁定或已开放的清单参与就绪计算，草稿和已关闭/失效清单不计入
            if (!Set.of(ReleaseStatus.LOCKED, ReleaseStatus.OPEN).contains(release.status())) continue;
            ReleaseRevision revision = currentRevision(release);
            // 修订范围必须与当前计划一致且未超过开放领取截止时间
            if (!sameScope(revision, plan) || !now.isBefore(revision.openUntil())) continue;
            List<ReleaseItem> items = currentItems(release);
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
     * 资产版本或许可撤回时的联动入口：查找包含该版本的发布清单并逐个撤回，使领取失效并生成外部副本处置。
     *
     * @param workspaceId 工作空间 ID
     * @param versionId 被撤回或许可失效的资产版本 ID
     * @param reason 撤回原因，为空时使用默认说明
     * @param actorId 触发撤回的操作人 ID
     * @param request 请求元数据
     * @param now 本次联动失效使用的统一时间
     */
    @Override
    public void invalidateContent(
            UUID workspaceId,
            UUID versionId,
            String reason,
            UUID actorId,
            RequestMetadata request,
            OffsetDateTime now) {
        String normalizedReason = reason == null || reason.isBlank() ? "内容版本已撤回或许可已失效" : reason.trim();
        // 锁定工作空间资格，串行化并发撤回与领取请求
        workspaces.lockQualification(workspaceId);
        List<Release> affected = distribution.listReleasesContainingVersion(workspaceId, versionId).stream()
                // 按清单 ID 固定加锁顺序，降低并发批量撤回时的死锁风险
                .sorted(Comparator.comparing(release -> release.id().toString()))
                .toList();
        for (Release candidate : affected) {
            distribution.lockRelease(workspaceId, candidate.id());
            Release release = requireRelease(workspaceId, candidate.id());
            // 已撤回清单无需重复处理
            if (release.status() == ReleaseStatus.INVALIDATED) continue;
            Release invalidated = invalidateOne(release, normalizedReason, actorId, now);
            audit.recordSuccess(
                    AuditContext.actor(workspaceId, actorId, request),
                    AuditAction.RELEASE_INVALIDATE,
                    "Release",
                    invalidated.id());
        }
    }

    /**
     * 将单个发布清单置为已撤回，同时失效其名下有效领取，并按已核验回执去重生成待处置的外部副本记录。
     *
     * @param release 待撤回的发布清单
     * @param reason 撤回原因
     * @param actorId 操作人 ID
     * @param now 操作时间
     * @return 撤回后的发布清单；已撤回时原样返回
     */
    private Release invalidateOne(Release release, String reason, UUID actorId, OffsetDateTime now) {
        if (release.status() == ReleaseStatus.INVALIDATED) return release;
        Release invalidated = distribution.updateRelease(release.invalidate(actorId, now));
        // 联动失效该清单下所有有效领取
        distribution.invalidateClaims(release.workspaceId(), release.id(), reason, now);
        ReleaseRevision revision = currentRevision(release);
        List<ChannelReceipt> receipts = distribution.listReceipts(release.workspaceId(), release.id(), revision.id());
        Set<String> seen = new LinkedHashSet<>();
        for (ChannelReceipt receipt : receipts) {
            // 仅已核验回执代表外部渠道曾正式发布，需要生成外部副本处置
            if (receipt.status() != ReceiptStatus.VERIFIED) continue;
            // 按内容项、目标标识和版本组合去重，避免同一外部副本重复生成处置任务
            String key = receipt.releaseItemId() + "|" + receipt.targetIdentity() + "|" + receipt.assetVersionId();
            if (!seen.add(key)) continue;
            distribution.createDisposition(ExternalCopyDisposition.pending(
                    release.workspaceId(),
                    release.id(),
                    receipt.releaseItemId(),
                    receipt.assetVersionId(),
                    receipt.targetIdentity(),
                    receipt.entryUrl(),
                    actorId,
                    now));
        }
        return invalidated;
    }

    /**
     * 组装发布清单完整详情，包含当前修订、内容项、渠道回执、外部副本处置和开放前阻断原因。
     *
     * @param release 发布清单聚合
     * @return 发布清单完整详情
     */
    private ReleaseDetail detail(Release release) {
        ReleaseRevision revision = currentRevision(release);
        List<ReleaseItem> items = distribution.listItems(release.workspaceId(), revision.id());
        List<ChannelReceipt> receipts = distribution.listReceipts(release.workspaceId(), release.id(), revision.id());
        // 详情最多展示前 100 条外部副本处置记录
        List<ExternalCopyDisposition> dispositions =
                distribution.listDispositions(release.workspaceId(), release.id(), 0, 100).stream()
                        .toList();
        return new ReleaseDetail(
                release, revision, items, receipts, dispositions, openBlockers(release, OffsetDateTime.now(clock)));
    }

    /**
     * 组装不加载外部副本处置记录的发布清单详情，供列表场景复用详情结构。
     *
     * @param release 发布清单聚合
     * @return 外部副本处置列表为空的发布清单详情
     */
    private ReleaseDetail detailWithoutDispositions(Release release) {
        ReleaseRevision revision = currentRevision(release);
        List<ReleaseItem> items = distribution.listItems(release.workspaceId(), revision.id());
        List<ChannelReceipt> receipts = distribution.listReceipts(release.workspaceId(), release.id(), revision.id());
        // 列表场景不查询外部副本处置，以空列表占位
        return new ReleaseDetail(
                release, revision, items, receipts, List.of(), openBlockers(release, OffsetDateTime.now(clock)));
    }

    /**
     * 计算已锁定发布清单开放前的阻断原因：开放窗口已结束、内容项缺少最新已核验回执或版本资格失效。
     *
     * @param release 发布清单
     * @param now 当前时间
     * @return 阻断原因列表；非已锁定清单返回空列表
     */
    private List<String> openBlockers(Release release, OffsetDateTime now) {
        // 只有已锁定且待开放的清单才需要展示开放阻断原因
        if (release.status() != ReleaseStatus.LOCKED) return List.of();
        ReleaseRevision revision = currentRevision(release);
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
            String eligibility = eligibilityProblem(release.workspaceId(), item, revision);
            if (eligibility != null) blockers.add("内容项“" + item.title() + "”" + eligibility);
        }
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
            var asset = assets.findById(workspaceId, command.assetId())
                    .orElseThrow(() -> new ApplicationExceptions.NotFound("发布清单资产不存在"));
            if (asset.status() == AssetStatus.WITHDRAWN) {
                throw new ApplicationExceptions.Conflict("已撤回资产不能加入发布清单");
            }
            AssetVersion version = versions.find(workspaceId, command.assetId(), command.versionId())
                    .orElseThrow(() -> new ApplicationExceptions.NotFound("发布清单版本不存在"));
            requireEligibleVersion(version, plan);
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
     * 校验资产版本满足锁入发布清单的资格：已正式发布、许可已核验且覆盖计划发布范围、全部文件已登记并通过安全检查。
     *
     * @param version 待校验的资产版本
     * @param plan 关联的内容准备计划
     */
    private void requireEligibleVersion(AssetVersion version, PreparationPlan plan) {
        if (version.status() != VersionStatus.PUBLISHED) {
            throw new ApplicationExceptions.Conflict("只有当前已正式发布的版本可以锁入发布清单");
        }
        // 许可必须已核验，且授权范围覆盖计划声明的完整发布范围
        if (version.licenseStatus() != LicenseStatus.VERIFIED
                || !version.content().sourceLicense().covers(plan.publicationScope())) {
            throw new ApplicationExceptions.Conflict("版本来宾许可未核验或未覆盖发布清单完整用途范围");
        }
        // 逐文件确认已完成登记且安全扫描结果为干净
        for (UUID fileId : version.content().fileIds()) {
            ContentFile file = files.findById(version.workspaceId(), fileId)
                    .orElseThrow(() -> new ApplicationExceptions.NotFound("版本文件不存在"));
            if (file.securityStatus() != SecurityStatus.CLEAN || file.uploadStatus() != UploadStatus.IMPORTED) {
                throw new ApplicationExceptions.Conflict("版本文件必须已确认登记并通过安全检查");
            }
        }
    }

    /**
     * 检查发布清单内容项对应的资产版本当前是否仍满足领取条件。
     *
     * @param workspaceId 工作空间 ID
     * @param item 发布清单内容项
     * @param revision 内容项所属发布清单修订
     * @return 不满足资格时返回原因说明；仍符合资格时返回 null
     */
    private String eligibilityProblem(UUID workspaceId, ReleaseItem item, ReleaseRevision revision) {
        var asset = assets.findById(workspaceId, item.assetId()).orElse(null);
        if (asset == null || asset.status() == AssetStatus.WITHDRAWN) return "资产已撤回或不存在";
        AssetVersion version = versions.find(workspaceId, item.assetId(), item.assetVersionId())
                .orElse(null);
        if (version == null) return "版本不存在";
        if (version.status() != VersionStatus.PUBLISHED) return "版本已撤回或不再是正式版本";
        // 复核许可有效性及授权范围是否仍覆盖该修订的发布范围
        if (version.licenseStatus() != LicenseStatus.VERIFIED
                || !version.content().sourceLicense().covers(revision.publicationScope())) {
            return "许可未核验或不再覆盖清单范围";
        }
        // 复核版本全部文件是否仍存在、已登记且安全扫描干净
        for (UUID fileId : version.content().fileIds()) {
            ContentFile file = files.findById(workspaceId, fileId).orElse(null);
            if (file == null
                    || file.securityStatus() != SecurityStatus.CLEAN
                    || file.uploadStatus() != UploadStatus.IMPORTED) {
                return "文件缺失或未通过安全检查";
            }
        }
        return null;
    }

    /**
     * 构建领取详情视图；有效领取加载最近 100 条访问事件，已失效领取不加载事件。
     *
     * @param claim 领取记录
     * @return 领取详情视图
     */
    private ClaimView claimView(Claim claim) {
        List<ClaimAccessEvent> events = claim.status() == ClaimStatus.ACTIVE
                ? distribution.listClaimEvents(claim.workspaceId(), claim.id(), 0, 100)
                : List.of();
        return claimView(claim, events);
    }

    /**
     * 构建领取详情视图，汇总领取、清单、修订、内容项、版本文件、访问事件与当前访问阻断原因。
     *
     * @param claim 领取记录
     * @param events 已加载的访问事件列表
     * @return 领取详情视图
     */
    private ClaimView claimView(Claim claim, List<ClaimAccessEvent> events) {
        Release release = requireRelease(claim.workspaceId(), claim.releaseId());
        ReleaseRevision revision = revisionForClaim(claim, release);
        ReleaseItem item = distribution
                .findItem(claim.workspaceId(), revision.id(), claim.releaseItemId())
                .orElseThrow(() -> new ApplicationExceptions.NotFound("发布清单内容项不存在"));
        String blocked = claimBlockedReason(claim, release, item, revision);
        AssetVersion version =
                version(claim.workspaceId(), claim.assetVersionId()).orElse(null);
        // 仅暴露仍存在的内容文件，版本缺失时返回空文件列表
        List<ContentFile> claimFiles = version == null
                ? List.of()
                : version.content().fileIds().stream()
                        .map(fileId ->
                                files.findById(claim.workspaceId(), fileId).orElse(null))
                        .filter(Objects::nonNull)
                        .toList();
        return new ClaimView(
                claim, release, revision, item, claimFiles, events, blocked == null, blocked == null ? "" : blocked);
    }

    /**
     * 判断领取当前是否被阻断并返回原因：领取失效、清单不可用或内容项版本资格失效。
     *
     * @param claim 领取记录
     * @param release 领取对应的发布清单
     * @param item 领取对应的内容项
     * @param revision 领取对应的清单修订
     * @return 阻断原因；可正常访问时返回 null
     */
    private String claimBlockedReason(Claim claim, Release release, ReleaseItem item, ReleaseRevision revision) {
        if (claim.status() != ClaimStatus.ACTIVE) return claim.invalidationReason();
        if (!release.isAvailable()) return "发布清单未开放、已关闭或已失效";
        String eligibility = eligibilityProblem(release.workspaceId(), item, revision);
        return eligibility;
    }

    /**
     * 获取领取对应的发布清单当前修订；若领取基于旧修订则拒绝访问。
     *
     * @param claim 领取记录
     * @param release 领取对应的发布清单
     * @return 与领取修订一致的当前修订
     */
    private ReleaseRevision revisionForClaim(Claim claim, Release release) {
        ReleaseRevision revision = currentRevision(release);
        // 领取锁定在创建时的修订上，清单修订变更后旧领取不能继续使用
        if (!revision.id().equals(claim.releaseRevisionId())) {
            throw new ApplicationExceptions.Conflict("领取对应的发布清单修订已过期");
        }
        return revision;
    }

    /**
     * 校验当前成员是否可以查看指定领取记录：仅领取人本人或具备管理类角色可见。
     *
     * @param context 当前工作空间上下文
     * @param claim 目标领取记录
     */
    private void requireClaimVisible(WorkspaceContext context, Claim claim) {
        // 不可见时按记录不存在处理，避免泄露他人领取信息
        if (!isBroadClaimReader(context.membership()) && !claim.consumerId().equals(context.actorId())) {
            throw new ApplicationExceptions.NotFound("领取记录不存在");
        }
    }

    /**
     * 判断成员是否具备查看全部领取记录的角色（运营、发布或只读）。
     *
     * @param membership 工作空间成员关系
     * @return 具备任一宽泛读取角色时为 true
     */
    private boolean isBroadClaimReader(WorkspaceMembership membership) {
        return membership.roles().stream()
                .anyMatch(Set.of(WorkspaceRole.OPERATOR, WorkspaceRole.PUBLISHER, WorkspaceRole.VIEWER)::contains);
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

    /**
     * 按工作空间和清单 ID 获取发布清单，不存在时抛出未找到异常。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID
     * @return 发布清单
     */
    private Release requireRelease(UUID workspaceId, UUID releaseId) {
        return distribution
                .findRelease(workspaceId, releaseId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound("发布清单不存在"));
    }

    /**
     * 获取发布清单并校验乐观锁版本号，版本不一致时抛出冲突异常。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID
     * @param expectedVersion 调用方持有的锁版本号
     * @return 版本匹配的发布清单
     */
    private Release requireExpectedRelease(UUID workspaceId, UUID releaseId, long expectedVersion) {
        Release release = requireRelease(workspaceId, releaseId);
        if (release.lockVersion() != expectedVersion) {
            throw new ApplicationExceptions.Conflict("发布清单已被修改，请刷新后重试");
        }
        return release;
    }

    /**
     * 按工作空间和领取 ID 获取领取记录，不存在时抛出未找到异常。
     *
     * @param workspaceId 工作空间 ID
     * @param claimId 领取记录 ID
     * @return 领取记录
     */
    private Claim requireClaim(UUID workspaceId, UUID claimId) {
        return distribution
                .findClaim(workspaceId, claimId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound("领取记录不存在"));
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
     * 获取发布清单当前修订号的修订记录，缺失时抛出未找到异常。
     *
     * @param release 发布清单
     * @return 当前修订
     */
    private ReleaseRevision currentRevision(Release release) {
        return distribution
                .findRevision(release.workspaceId(), release.id(), release.currentRevisionNo())
                .orElseThrow(() -> new ApplicationExceptions.NotFound("发布清单修订不存在"));
    }

    /**
     * 查询发布清单当前修订下的全部内容项。
     *
     * @param release 发布清单
     * @return 当前修订的内容项列表
     */
    private List<ReleaseItem> currentItems(Release release) {
        return distribution.listItems(
                release.workspaceId(), currentRevision(release).id());
    }

    /**
     * 按工作空间和版本 ID 查询资产版本。
     *
     * @param workspaceId 工作空间 ID
     * @param versionId 资产版本 ID
     * @return 资产版本，可为空
     */
    private java.util.Optional<AssetVersion> version(UUID workspaceId, UUID versionId) {
        return versions.findByWorkspaceAndId(workspaceId, versionId);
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
        ReleaseRevision revision = currentRevision(existing);
        List<ReleaseItem> items = currentItems(existing);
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
     * 校验领取当前可访问：领取仍有效、清单仍开放且内容项版本资格有效；不满足时记录拒绝审计并抛出无权限。
     *
     * @param claim 领取记录
     * @param actorId 当前操作人 ID
     * @param request 请求元数据
     */
    private void requireClaimAccessible(Claim claim, UUID actorId, RequestMetadata request) {
        if (claim.status() != ClaimStatus.ACTIVE) {
            denyClaim(claim.workspaceId(), actorId, claim.releaseId(), "领取记录已失效", AuditAction.CLAIM_ACCESS, request);
        }
        Release release = requireRelease(claim.workspaceId(), claim.releaseId());
        if (!release.isAvailable()) {
            denyClaim(claim.workspaceId(), actorId, release.id(), "发布清单未开放、已关闭或已失效", AuditAction.CLAIM_ACCESS, request);
        }
        ReleaseRevision revision = revisionForClaim(claim, release);
        ReleaseItem item = distribution
                .findItem(claim.workspaceId(), revision.id(), claim.releaseItemId())
                .orElseThrow(() -> new ApplicationExceptions.NotFound("发布清单内容项不存在"));
        String eligibility = eligibilityProblem(claim.workspaceId(), item, revision);
        if (eligibility != null) {
            denyClaim(claim.workspaceId(), actorId, release.id(), eligibility, AuditAction.CLAIM_ACCESS, request);
        }
    }

    /**
     * 记录拒绝访问审计并抛出禁止访问异常，用于领取相关的权限与状态拦截。
     *
     * @param workspaceId 工作空间 ID
     * @param actorId 操作人 ID
     * @param releaseId 关联发布清单 ID，作为审计对象
     * @param detail 拒绝原因说明
     * @param action 审计动作
     * @param request 请求元数据
     */
    private void denyClaim(
            UUID workspaceId,
            UUID actorId,
            UUID releaseId,
            String detail,
            AuditAction action,
            RequestMetadata request) {
        audit.recordDenied(AuditContext.actor(workspaceId, actorId, request), action, "Release", releaseId);
        throw new ApplicationExceptions.Forbidden(detail);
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
        recordObject(workspaceId, actorId, action, "Release", objectId, request);
    }

    /**
     * 记录指定对象类型的成功审计。
     *
     * @param workspaceId 工作空间 ID
     * @param actorId 操作人 ID
     * @param action 审计动作
     * @param objectType 审计对象类型标识
     * @param objectId 审计对象 ID
     * @param request 请求元数据
     */
    private void recordObject(
            UUID workspaceId,
            UUID actorId,
            AuditAction action,
            String objectType,
            UUID objectId,
            RequestMetadata request) {
        audit.recordSuccess(AuditContext.actor(workspaceId, actorId, request), action, objectType, objectId);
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
     * 校验撤回原因不能为空。
     *
     * @param reason 撤回原因
     */
    private void requireReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new ApplicationExceptions.BadRequest("撤回原因不能为空");
        }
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
