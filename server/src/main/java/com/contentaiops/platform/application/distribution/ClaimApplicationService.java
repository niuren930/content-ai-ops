package com.contentaiops.platform.application.distribution;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.file.DownloadedFile;
import com.contentaiops.platform.application.file.FileDownloadPolicy;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.pagination.PageResult;
import com.contentaiops.platform.application.port.out.asset.AssetVersionRepository;
import com.contentaiops.platform.application.port.out.distribution.DistributionRepository;
import com.contentaiops.platform.application.port.out.file.ContentFileRepository;
import com.contentaiops.platform.application.port.out.file.FileStorage;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.application.workspace.WorkspaceContext;
import com.contentaiops.platform.domain.asset.AssetVersion;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.distribution.Claim;
import com.contentaiops.platform.domain.distribution.ClaimAccessEvent;
import com.contentaiops.platform.domain.distribution.ClaimEventType;
import com.contentaiops.platform.domain.distribution.ClaimStatus;
import com.contentaiops.platform.domain.distribution.Release;
import com.contentaiops.platform.domain.distribution.ReleaseItem;
import com.contentaiops.platform.domain.distribution.ReleaseRevision;
import com.contentaiops.platform.domain.file.ContentFile;
import com.contentaiops.platform.domain.insights.Metric;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

/** 编排受众可见清单、受控领取、查看、下载和使用确认。 */
@Service
public class ClaimApplicationService {
    /** 取用提交前与管理员停用操作串行，等待结束后复查资格。 */
    private final com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository spaces;

    private final DistributionRepository distribution;
    private final ReleaseLookup lookup;
    private final ReleaseEligibility eligibility;
    private final AssetVersionRepository versions;
    private final ContentFileRepository files;
    private final FileStorage storage;
    private final WorkspaceAccessService access;
    private final AuditService audit;
    private final Clock clock;
    /** 原件打开后，领取资格复查、下载证据和成功审计在同一短事务中完成。 */
    private final TransactionOperations transactions;

    /** 注入编排受众可见清单、受控领取、查看、下载和使用确认所需的协作对象。 */
    public ClaimApplicationService(
            DistributionRepository distribution,
            ReleaseLookup lookup,
            ReleaseEligibility eligibility,
            AssetVersionRepository versions,
            ContentFileRepository files,
            FileStorage storage,
            WorkspaceAccessService access,
            AuditService audit,
            Clock clock,
            TransactionOperations transactions,
            com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository spaces) {
        this.spaces = spaces;
        this.distribution = distribution;
        this.lookup = lookup;
        this.eligibility = eligibility;
        this.versions = versions;
        this.files = files;
        this.storage = storage;
        this.access = access;
        this.audit = audit;
        this.clock = clock;
        this.transactions = transactions;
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
                .sorted(Comparator.comparing(
                        release -> lookup.currentRevision(release).openFrom()))
                .skip(page.offset())
                .limit(page.fetchSize())
                .toList();
        PageResult<Release> pageResult = PageResult.fromFetched(ordered, page);
        Map<UUID, UUID> owned = new LinkedHashMap<>();
        for (var claim : distribution.ownClaims(
                workspaceId,
                actorId,
                pageResult.items().stream().map(Release::id).toList())) {
            owned.put(claim.releaseItemId(), claim.claimId());
        }
        return new PageResult<>(
                pageResult.items().stream()
                        .map(release -> {
                            var items = lookup.currentItems(release);
                            Map<UUID, UUID> myClaims = new LinkedHashMap<>();
                            for (ReleaseItem item : items) {
                                if (owned.containsKey(item.id())) myClaims.put(item.id(), owned.get(item.id()));
                            }
                            return new AvailableReleaseView(release, lookup.currentRevision(release), items, myClaims);
                        })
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
        if (requestKey == null) throw new ApplicationExceptions.BadRequest("受控领取幂等键不能为空");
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
        spaces.lockQualification(workspaceId);
        context = access.require(workspaceId, actorId, WorkspacePermission.CLAIM_USE, request);
        // 锁定发布清单行，确保领取判定期间清单状态和当前修订不被并发修改
        distribution.lockRelease(workspaceId, releaseId);
        Release release = lookup.requireRelease(workspaceId, releaseId);
        ReleaseRevision revision = lookup.currentRevision(release);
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
        String problem = eligibility.accessProblem(workspaceId, item, revision, OffsetDateTime.now(clock));
        if (problem != null) throw new ApplicationExceptions.Conflict("当前版本不能领取：" + problem);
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
        recordClaim(workspaceId, actorId, AuditAction.CLAIM_CREATE, claim.id(), request);
        return claimView(claim);
    }

    /**
     * 查询单个领取记录详情及最近访问事件，非本人领取需具备运营、发布或只读角色才可见。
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
        Claim claim = requireOwnClaim(workspaceId, claimId, actorId, request);
        spaces.lockQualification(workspaceId);
        // 查看先判断清单是否开放，避免在关闭后透露修订信息。
        Release release = requireActiveClaimRelease(claim, actorId, request);
        requireOpen(release, actorId, request);
        requireCurrentAccess(claim, actorId, request);
        OffsetDateTime now = OffsetDateTime.now(clock);
        // 访问事件用于领取后的追溯与合规审计
        distribution.appendClaimEvent(ClaimAccessEvent.create(
                workspaceId, claim.id(), actorId, ClaimEventType.VIEWED, null, "查看领取内容详情", now));
        recordClaim(workspaceId, actorId, AuditAction.CLAIM_ACCESS, claim.id(), request);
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
        Claim claim = requireOwnClaim(workspaceId, claimId, actorId, request);
        spaces.lockQualification(workspaceId);
        requireCurrentAccess(claim, actorId, request);
        String detail = note == null || note.isBlank() ? "确认已经使用领取内容" : note.trim();
        OffsetDateTime now = OffsetDateTime.now(clock);
        distribution.appendClaimEvent(ClaimAccessEvent.create(
                workspaceId, claim.id(), actorId, ClaimEventType.CONFIRMED_USE, null, detail, now));
        recordClaim(workspaceId, actorId, AuditAction.CLAIM_ACCESS, claim.id(), request);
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
    public DownloadedFile downloadClaimFile(
            UUID workspaceId, UUID claimId, UUID fileId, UUID actorId, RequestMetadata request) {
        ContentFile file = requireClaimFile(workspaceId, claimId, fileId, actorId, request);
        return DownloadedFile.open(
                storage,
                file,
                "文件内容暂时不可读取",
                () -> transactions.executeWithoutResult(status -> {
                    spaces.lockQualification(workspaceId);
                    DownloadedFile.requireSameObject(
                            file, requireClaimFile(workspaceId, claimId, fileId, actorId, request));
                    distribution.appendClaimEvent(ClaimAccessEvent.create(
                            workspaceId,
                            claimId,
                            actorId,
                            ClaimEventType.DOWNLOADED,
                            file.id(),
                            "下载领取版本文件 " + file.originalName(),
                            OffsetDateTime.now(clock)));
                    recordClaim(workspaceId, actorId, AuditAction.CLAIM_ACCESS, claimId, request);
                }));
    }

    /** 复用首次授权顺序，等待期间清单失效或受众变更均不能被记为下载成功。 */
    private ContentFile requireClaimFile(
            UUID workspaceId, UUID claimId, UUID fileId, UUID actorId, RequestMetadata request) {
        Claim claim = requireOwnClaim(workspaceId, claimId, actorId, request);
        // 下载沿用先核对修订、再检查开放状态的顺序，保持冲突与拒绝的优先级。
        Release release = requireActiveClaimRelease(claim, actorId, request);
        revisionForClaim(claim, release);
        requireOpen(release, actorId, request);
        requireCurrentAccess(claim, actorId, request);
        AssetVersion version = version(workspaceId, claim.assetVersionId())
                .orElseThrow(() -> new ApplicationExceptions.NotFound("领取版本不存在"));
        // 只允许下载领取版本自身包含的文件
        if (!version.content().fileIds().contains(fileId)) {
            throw new ApplicationExceptions.NotFound("领取版本文件不存在");
        }
        ContentFile file =
                files.findById(workspaceId, fileId).orElseThrow(() -> new ApplicationExceptions.NotFound("文件不存在"));
        // 按安全扫描状态分流：隔离、扫描失败禁止下载，扫描中返回冲突
        FileDownloadPolicy.DELIVERY.requireClean(file);
        return file;
    }

    /** 服务端限定本人或全空间，客户端只能主动缩小读取范围。 */
    private UUID consumer(UUID workspaceId, UUID actorId, boolean mine, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.CLAIM_READ, request);
        return !mine && context.membership().broadRead(WorkspacePermission.CLAIM_READ) ? null : actorId;
    }

    /** 人员和单位统计共用相同的权限边界，明细另需成员管理权。 */
    private boolean canReadProgressDetails(UUID workspaceId, UUID releaseId, UUID actorId, RequestMetadata request) {
        var member = access.require(workspaceId, actorId, WorkspacePermission.CLAIM_READ, request)
                .membership();
        if (!member.broadRead(WorkspacePermission.CLAIM_READ) || !member.broadRead(WorkspacePermission.RELEASE_READ)) {
            denyClaim(workspaceId, actorId, releaseId, "查看应领进度需要整个空间的清单和领取读取权限", AuditAction.CLAIM_ACCESS, request);
        }
        return member.isAdministrator();
    }
    /**
     * 组织归属历史报表，明细与数量按同一个数据库快照生成。
     * @param counts 单位汇总，历史未知时为空
     * @param units 单位分页，未获授权或无快照时为空
     */
    public record UnitProgress(
            DistributionRepository.UnitCounts counts, PageResult<DistributionRepository.UnitLine> units) {}

    /** 只根据指定空间的开放修订汇总，不能根据今日成员推测历史。 */
    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public UnitProgress unitProgress(
            UUID workspaceId,
            UUID releaseId,
            PageRequest page,
            UUID actorId,
            RequestMetadata request,
            DistributionRepository.UnitFilter filter) {
        boolean details = canReadProgressDetails(workspaceId, releaseId, actorId, request);
        var revision = lookup.currentRevision(lookup.requireRelease(workspaceId, releaseId));
        var counts = distribution.unitCounts(workspaceId, revision.id());
        if (counts == null || !details) return new UnitProgress(counts, null);
        return new UnitProgress(
                counts,
                PageResult.fromFetched(
                        distribution.unitLines(workspaceId, revision.id(), page.offset(), page.fetchSize(), filter),
                        page));
    }

    /**
     * 名单统计与待跟进分页取自同一快照，人员明细另需管理权限。
     * @param counts 开放时名单的进度，历史清单无快照时为空
     * @param missing 仅成员管理员可见的未领齐名单，未授权或无快照时为空
     */
    public record TargetProgress(
            DistributionRepository.TargetCounts counts, PageResult<DistributionRepository.MissingRecipient> missing) {}

    /** 清单与领取均须全空间读取，不从本人记录倒推团队进度；无名单时不使用今天的成员替代历史。 */
    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public TargetProgress targetProgress(
            UUID workspaceId, UUID releaseId, PageRequest page, UUID actorId, RequestMetadata request) {
        boolean details = canReadProgressDetails(workspaceId, releaseId, actorId, request);
        var revision = lookup.currentRevision(lookup.requireRelease(workspaceId, releaseId));
        var counts = distribution.targetCounts(workspaceId, revision.id());
        if (counts == null || !details) return new TargetProgress(counts, null);
        return new TargetProgress(
                counts,
                PageResult.fromFetched(
                        distribution.missingRecipients(workspaceId, revision.id(), page.offset(), page.fetchSize()),
                        page));
    }

    /** 以同一冻结名单核对整包和单项，只有平台内事件可作为确认使用的依据。
     * @param workspaceId 当前空间
     * @param releaseId 选择的清单
     * @param revisionId 锁定修订标识
     * @param revisionNo 清单修订序号
     * @param observedAt 本次观察时刻
     * @param capturedAt 应领名单捕获时刻，无快照时缺省
     * @param claimRate 至少领取一项的应领人数占比
     * @param useRate 至少确认使用一项的应领人数占比
     * @param downloaded 至少有过一次下载事件的应领人数
     * @param complete 领齐整个清单的人数
     * @param allConfirmed 全部内容项均确认使用的人数
     * @param items 每个内容项的领取、下载和确认去重人数
     */
    public record UsageReport(
            UUID workspaceId,
            UUID releaseId,
            UUID revisionId,
            int revisionNo,
            OffsetDateTime observedAt,
            OffsetDateTime capturedAt,
            Metric claimRate,
            Metric useRate,
            Long downloaded,
            Long complete,
            Long allConfirmed,
            List<DistributionRepository.Usage> items) {}
    /** 不依据当前受众推断历史分母，无快照时不将缺记录误报为零使用。 */
    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public UsageReport usage(UUID workspaceId, UUID releaseId, UUID actorId, RequestMetadata request) {
        canReadProgressDetails(workspaceId, releaseId, actorId, request);
        var revision = lookup.currentRevision(lookup.requireRelease(workspaceId, releaseId));
        var now = OffsetDateTime.now(clock);
        var counts = distribution.targetCounts(workspaceId, revision.id());
        var rows = counts == null
                ? List.<DistributionRepository.Usage>of()
                : distribution.usage(workspaceId, revision.id());
        audit.recordReadSuccess(
                AuditContext.actor(workspaceId, actorId, request), AuditAction.USAGE_REPORT, "Release", releaseId);
        if (counts == null)
            return new UsageReport(
                    workspaceId,
                    releaseId,
                    revision.id(),
                    revision.revisionNo(),
                    now,
                    null,
                    Metric.unavailable("core.claim_rate", "PERCENT", "NO_SNAPSHOT"),
                    Metric.unavailable("core.use_rate", "PERCENT", "NO_SNAPSHOT"),
                    null,
                    null,
                    null,
                    List.of());
        var total = rows.getFirst();
        return new UsageReport(
                workspaceId,
                releaseId,
                revision.id(),
                revision.revisionNo(),
                now,
                counts.capturedAt(),
                Metric.percent("core.claim_rate", total.claimed(), counts.expected()),
                Metric.percent("core.use_rate", total.confirmed(), counts.expected()),
                total.downloaded(),
                counts.complete(),
                counts.confirmed(),
                List.copyOf(rows.subList(1, rows.size())));
    }

    /** 只返回当前身份在该清单可读取的领取计数，空结果不泄露清单是否存在。 */
    @Transactional(readOnly = true)
    public List<DistributionRepository.ClaimCount> claimCounts(
            UUID workspaceId, UUID releaseId, UUID actorId, RequestMetadata request) {
        return distribution.claimCounts(workspaceId, consumer(workspaceId, actorId, false, request), releaseId);
    }

    /**
     * 分页查询领取记录；管理类角色可查看全部，普通消费者仅能查看自己的领取。
     * @param mine 仅限本人领取
     * @param confirmed 仅限曾确认使用
     * @param invalidated 仅限失效记录
     * @param keyword 标题或关联标识搜索词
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
            UUID workspaceId,
            UUID releaseId,
            boolean mine,
            boolean confirmed,
            boolean invalidated,
            String keyword,
            PageRequest page,
            UUID actorId,
            RequestMetadata request) {
        UUID consumerId = consumer(workspaceId, actorId, mine, request);
        var filter = new DistributionRepository.ClaimFilter(
                confirmed, invalidated, keyword == null || keyword.isBlank() ? null : keyword.strip());
        List<Claim> fetched =
                distribution.listClaims(workspaceId, consumerId, releaseId, filter, page.offset(), page.fetchSize());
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
        Release release = lookup.requireRelease(claim.workspaceId(), claim.releaseId());
        ReleaseRevision revision = revisionForClaim(claim, release);
        ReleaseItem item = distribution
                .findItem(claim.workspaceId(), revision.id(), claim.releaseItemId())
                .orElseThrow(() -> new ApplicationExceptions.NotFound("发布清单内容项不存在"));
        String blocked = claimBlockedReason(claim, release, item, revision);
        AssetVersion version =
                version(claim.workspaceId(), claim.assetVersionId()).orElse(null);
        // 仅暴露仍存在的内容文件，版本缺失时返回空文件列表
        List<ContentFile> claimFiles = version == null || blocked != null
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
        var membership =
                access.findMembership(claim.workspaceId(), claim.consumerId()).orElse(null);
        if (membership == null) return "领取成员已失效";
        if (!membership.allows(WorkspacePermission.CLAIM_USE)) return "当前成员无领取使用权限";
        if (!membership.belongsToAudience(revision.audience())) return "当前成员已不属于清单受众组";
        if (!revision.openAt(OffsetDateTime.now(clock))) return "当前不在开放领取窗口内";
        return eligibility.accessProblem(release.workspaceId(), item, revision, OffsetDateTime.now(clock));
    }

    /**
     * 获取领取对应的发布清单当前修订；若领取基于旧修订则拒绝访问。
     *
     * @param claim 领取记录
     * @param release 领取对应的发布清单
     * @return 与领取修订一致的当前修订
     */
    private ReleaseRevision revisionForClaim(Claim claim, Release release) {
        ReleaseRevision revision = lookup.currentRevision(release);
        // 领取锁定在创建时的修订上，清单修订变更后旧领取不能继续使用
        if (!revision.id().equals(claim.releaseRevisionId())) {
            throw new ApplicationExceptions.Conflict("领取对应的发布清单修订已过期");
        }
        return revision;
    }

    /**
     * 校验当前成员是否可以查看指定领取记录：仅领取人本人或具备运营、发布或只读角色可见。
     *
     * @param context 当前工作空间上下文
     * @param claim 目标领取记录
     */
    private void requireClaimVisible(WorkspaceContext context, Claim claim) {
        // 不可见时按记录不存在处理，避免泄露他人领取信息
        if (!context.membership().broadRead(WorkspacePermission.CLAIM_READ)
                && !claim.consumerId().equals(context.actorId())) {
            throw new ApplicationExceptions.NotFound("领取记录不存在");
        }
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
     * 按工作空间和版本 ID 查询资产版本。
     *
     * @param workspaceId 工作空间 ID
     * @param versionId 资产版本 ID
     * @return 资产版本，可为空
     */
    private java.util.Optional<AssetVersion> version(UUID workspaceId, UUID versionId) {
        return versions.findByWorkspaceAndId(workspaceId, versionId);
    }

    /** 所有领取后的取用操作复核当前受众、窗口、许可与文件状态，拒绝事件独立留存。 */
    private void requireCurrentAccess(Claim claim, UUID actorId, RequestMetadata request) {
        var context = access.require(claim.workspaceId(), actorId, WorkspacePermission.CLAIM_USE, request);
        Release release = requireActiveClaimRelease(claim, actorId, request);
        requireOpen(release, actorId, request);
        ReleaseRevision revision = revisionForClaim(claim, release);
        if (!context.membership().belongsToAudience(revision.audience())) {
            denyClaim(claim.workspaceId(), actorId, release.id(), "当前成员已不属于清单受众组", AuditAction.CLAIM_ACCESS, request);
        }
        if (!revision.openAt(OffsetDateTime.now(clock))) {
            denyClaim(claim.workspaceId(), actorId, release.id(), "当前不在开放领取窗口内", AuditAction.CLAIM_ACCESS, request);
        }
        ReleaseItem item = distribution
                .findItem(claim.workspaceId(), revision.id(), claim.releaseItemId())
                .orElseThrow(() -> new ApplicationExceptions.NotFound("发布清单内容项不存在"));
        String problem = eligibility.accessProblem(claim.workspaceId(), item, revision, OffsetDateTime.now(clock));
        if (problem != null)
            denyClaim(claim.workspaceId(), actorId, release.id(), problem, AuditAction.CLAIM_ACCESS, request);
    }

    /** 查看、确认使用和下载均须由领取人本人执行，宽泛读权限不能代替本人身份。 */
    private Claim requireOwnClaim(UUID workspaceId, UUID claimId, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.CLAIM_USE, request);
        Claim claim = requireClaim(workspaceId, claimId);
        if (!claim.consumerId().equals(actorId)) throw new ApplicationExceptions.NotFound("领取记录不存在");
        return claim;
    }

    /** 查看和下载时，先拒绝已失效领取并记录审计，再读取对应清单。 */
    private Release requireActiveClaimRelease(Claim claim, UUID actorId, RequestMetadata request) {
        if (claim.status() != ClaimStatus.ACTIVE) {
            denyClaim(claim.workspaceId(), actorId, claim.releaseId(), "领取记录已失效", AuditAction.CLAIM_ACCESS, request);
        }
        return lookup.requireRelease(claim.workspaceId(), claim.releaseId());
    }

    /** 检查清单状态；受众与窗口由统一取用校验补充。 */
    private void requireOpen(Release release, UUID actorId, RequestMetadata request) {
        if (!release.isAvailable()) {
            denyClaim(
                    release.workspaceId(), actorId, release.id(), "发布清单未开放、已关闭或已失效", AuditAction.CLAIM_ACCESS, request);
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

    /** 领取和访问事件的成功审计随业务事务提交。 */
    private void recordClaim(
            UUID workspaceId, UUID actorId, AuditAction action, UUID claimId, RequestMetadata request) {
        audit.recordSuccess(AuditContext.actor(workspaceId, actorId, request), action, "Claim", claimId);
    }
}
