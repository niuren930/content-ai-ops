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

    @Transactional(readOnly = true)
    public PageResult<ReleaseDetail> listReleases(
            UUID workspaceId, ReleaseStatus status, PageRequest page, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.RELEASE_READ, request);
        List<Release> fetched = distribution.listReleases(workspaceId, status, page.offset(), page.fetchSize());
        PageResult<Release> pageResult = PageResult.fromFetched(fetched, page);
        return new PageResult<>(
                pageResult.items().stream().map(this::detailWithoutDispositions).toList(),
                pageResult.page(),
                pageResult.size(),
                pageResult.hasMore());
    }

    @Transactional(readOnly = true)
    public ReleaseDetail detail(UUID workspaceId, UUID releaseId, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.RELEASE_READ, request);
        Release release = requireRelease(workspaceId, releaseId);
        return detail(release);
    }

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
            if (!sameReleaseRequest(
                    existing, planId, title, itemCommands, openFrom, openUntil, resolvedTimezone, note)) {
                throw new ApplicationExceptions.Conflict("同一幂等键不能用于不同的发布清单");
            }
            return detail(existing);
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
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
        if (current.status() != ReleaseStatus.DRAFT) {
            throw new ApplicationExceptions.Conflict("只有草稿发布清单可以追加修订；已锁定清单请新建清单");
        }
        PreparationPlan plan = requirePlan(workspaceId, current.planId());
        OffsetDateTime now = OffsetDateTime.now(clock);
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

    @Transactional
    public ReleaseDetail lock(
            UUID workspaceId, UUID releaseId, long expectedVersion, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.RELEASE_CONTROL, request);
        Release current = requireExpectedRelease(workspaceId, releaseId, expectedVersion);
        List<ReleaseItem> currentItems = currentItems(current);
        if (currentItems.isEmpty()) {
            throw new ApplicationExceptions.Conflict("发布清单至少需要一个锁定版本才能锁定");
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        Release locked = current.lock(actorId, now);
        distribution.updateRelease(locked);
        record(workspaceId, actorId, AuditAction.RELEASE_LOCK, locked.id(), request);
        return detail(locked);
    }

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
            if (!sameReceiptRequest(
                    existing, releaseId, releaseItemId, targetIdentity, entryUrl, evidence, status, note)) {
                throw new ApplicationExceptions.Conflict("同一幂等键不能用于不同的渠道回执");
            }
            return existing;
        }
        workspaces.lockQualification(workspaceId);
        distribution.lockRelease(workspaceId, releaseId);
        Release release = requireRelease(workspaceId, releaseId);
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

    @Transactional
    public ReleaseDetail open(
            UUID workspaceId, UUID releaseId, long expectedVersion, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.RELEASE_CONTROL, request);
        Release current = requireExpectedRelease(workspaceId, releaseId, expectedVersion);
        OffsetDateTime now = OffsetDateTime.now(clock);
        List<String> blockers = openBlockers(current, now);
        if (!blockers.isEmpty()) {
            throw new ApplicationExceptions.Conflict("发布清单暂不能开放：" + String.join("；", blockers));
        }
        Release opened = current.open(actorId, now);
        distribution.updateRelease(opened);
        record(workspaceId, actorId, AuditAction.RELEASE_OPEN, opened.id(), request);
        return detail(opened);
    }

    @Transactional
    public ReleaseDetail close(
            UUID workspaceId, UUID releaseId, long expectedVersion, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.RELEASE_CONTROL, request);
        workspaces.lockQualification(workspaceId);
        distribution.lockRelease(workspaceId, releaseId);
        Release current = requireExpectedRelease(workspaceId, releaseId, expectedVersion);
        Release closed = current.close(actorId, OffsetDateTime.now(clock));
        distribution.updateRelease(closed);
        record(workspaceId, actorId, AuditAction.RELEASE_CLOSE, closed.id(), request);
        return detail(closed);
    }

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
        workspaces.lockQualification(workspaceId);
        distribution.lockRelease(workspaceId, releaseId);
        Release current = requireExpectedRelease(workspaceId, releaseId, expectedVersion);
        Release invalidated = invalidateOne(current, reason.trim(), actorId, OffsetDateTime.now(clock));
        record(workspaceId, actorId, AuditAction.RELEASE_INVALIDATE, invalidated.id(), request);
        return detail(invalidated);
    }

    @Transactional(readOnly = true)
    public PageResult<ExternalCopyDisposition> listDispositions(
            UUID workspaceId, UUID releaseId, PageRequest page, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.RELEASE_READ, request);
        requireRelease(workspaceId, releaseId);
        return PageResult.fromFetched(
                distribution.listDispositions(workspaceId, releaseId, page.offset(), page.fetchSize()), page);
    }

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
        if (current.lockVersion() != expectedVersion) {
            throw new ApplicationExceptions.Conflict("外部副本处置已被其他请求修改，请刷新后重试");
        }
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

    @Transactional(readOnly = true)
    public PageResult<AvailableReleaseView> availableReleases(
            UUID workspaceId, PageRequest page, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.CLAIM_READ, request);
        Set<String> audiences = context.membership().audienceGroups();
        if (audiences.isEmpty()) {
            return new PageResult<>(List.of(), page.page(), page.size(), false);
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        int wanted = Math.toIntExact(page.offset() + page.fetchSize());
        Map<UUID, Release> merged = new LinkedHashMap<>();
        for (String audience : audiences) {
            for (Release release : distribution.listAvailableReleases(workspaceId, audience, now, 0, wanted)) {
                merged.putIfAbsent(release.id(), release);
            }
        }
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
            if (!existing.releaseId().equals(releaseId)
                    || !existing.releaseItemId().equals(releaseItemId)) {
                throw new ApplicationExceptions.Conflict("同一幂等键不能用于不同的领取内容");
            }
            return claimView(existing);
        }
        distribution.lockRelease(workspaceId, releaseId);
        Release release = requireRelease(workspaceId, releaseId);
        ReleaseRevision revision = currentRevision(release);
        if (!context.membership().belongsToAudience(revision.audience())) {
            denyClaim(workspaceId, actorId, releaseId, "发布清单受众与当前成员受众组不匹配", AuditAction.CLAIM_CREATE, request);
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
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

    @Transactional(readOnly = true)
    public ClaimView claimDetail(UUID workspaceId, UUID claimId, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.CLAIM_READ, request);
        Claim claim = requireClaim(workspaceId, claimId);
        requireClaimVisible(context, claim);
        return claimView(claim, distribution.listClaimEvents(workspaceId, claimId, 0, 100));
    }

    @Transactional
    public ClaimView recordView(UUID workspaceId, UUID claimId, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.CLAIM_USE, request);
        Claim claim = requireClaim(workspaceId, claimId);
        if (!claim.consumerId().equals(actorId)) {
            throw new ApplicationExceptions.NotFound("领取记录不存在");
        }
        requireClaimAccessible(claim, actorId, request);
        OffsetDateTime now = OffsetDateTime.now(clock);
        distribution.appendClaimEvent(ClaimAccessEvent.create(
                workspaceId, claim.id(), actorId, ClaimEventType.VIEWED, null, "查看领取内容详情", now));
        recordObject(workspaceId, actorId, AuditAction.CLAIM_ACCESS, "Claim", claim.id(), request);
        return claimView(claim);
    }

    @Transactional
    public ClaimView confirmUse(UUID workspaceId, UUID claimId, String note, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.CLAIM_USE, request);
        Claim claim = requireClaim(workspaceId, claimId);
        if (!claim.consumerId().equals(actorId)) {
            throw new ApplicationExceptions.NotFound("领取记录不存在");
        }
        if (claim.status() != ClaimStatus.ACTIVE) {
            throw new ApplicationExceptions.Conflict("已失效领取不能确认使用");
        }
        AssetVersion version = version(workspaceId, claim.assetVersionId())
                .orElseThrow(() -> new ApplicationExceptions.NotFound("领取版本不存在"));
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

    @Transactional
    public DownloadedFile downloadClaimFile(
            UUID workspaceId, UUID claimId, UUID fileId, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.CLAIM_USE, request);
        Claim claim = requireClaim(workspaceId, claimId);
        if (!claim.consumerId().equals(actorId)) {
            throw new ApplicationExceptions.NotFound("领取记录不存在");
        }
        if (claim.status() != ClaimStatus.ACTIVE) {
            denyClaim(workspaceId, actorId, claim.releaseId(), "领取记录已失效", AuditAction.CLAIM_ACCESS, request);
        }
        Release release = requireRelease(workspaceId, claim.releaseId());
        ReleaseRevision revision = revisionForClaim(claim, release);
        if (!release.isAvailable()) {
            denyClaim(workspaceId, actorId, release.id(), "发布清单未开放、已关闭或已失效", AuditAction.CLAIM_ACCESS, request);
        }
        ReleaseItem item = distribution
                .findItem(workspaceId, revision.id(), claim.releaseItemId())
                .orElseThrow(() -> new ApplicationExceptions.NotFound("发布清单内容项不存在"));
        String eligibility = eligibilityProblem(workspaceId, item, revision);
        if (eligibility != null) {
            denyClaim(workspaceId, actorId, release.id(), eligibility, AuditAction.CLAIM_ACCESS, request);
        }
        AssetVersion version = version(workspaceId, claim.assetVersionId())
                .orElseThrow(() -> new ApplicationExceptions.NotFound("领取版本不存在"));
        if (!version.content().fileIds().contains(fileId)) {
            throw new ApplicationExceptions.NotFound("领取版本文件不存在");
        }
        ContentFile file =
                files.findById(workspaceId, fileId).orElseThrow(() -> new ApplicationExceptions.NotFound("文件不存在"));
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

    @Transactional(readOnly = true)
    public PageResult<ClaimView> listClaims(
            UUID workspaceId, UUID releaseId, PageRequest page, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.CLAIM_READ, request);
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
            if (!Set.of(ReleaseStatus.LOCKED, ReleaseStatus.OPEN).contains(release.status())) continue;
            ReleaseRevision revision = currentRevision(release);
            if (!sameScope(revision, plan) || !now.isBefore(revision.openUntil())) continue;
            List<ReleaseItem> items = currentItems(release);
            if (items.isEmpty()) continue;
            Map<UUID, ChannelReceipt> latestByItem =
                    latestReceipts(distribution.listReceipts(workspaceId, release.id(), revision.id()));
            for (ReleaseItem item : items) {
                ChannelReceipt receipt = latestByItem.get(item.id());
                if (receipt != null && receipt.status() == ReceiptStatus.VERIFIED) {
                    ready.add(item.assetVersionId());
                }
            }
        }
        return ready;
    }

    @Override
    public void invalidateContent(
            UUID workspaceId,
            UUID versionId,
            String reason,
            UUID actorId,
            RequestMetadata request,
            OffsetDateTime now) {
        String normalizedReason = reason == null || reason.isBlank() ? "内容版本已撤回或许可已失效" : reason.trim();
        workspaces.lockQualification(workspaceId);
        List<Release> affected = distribution.listReleasesContainingVersion(workspaceId, versionId).stream()
                .sorted(Comparator.comparing(release -> release.id().toString()))
                .toList();
        for (Release candidate : affected) {
            distribution.lockRelease(workspaceId, candidate.id());
            Release release = requireRelease(workspaceId, candidate.id());
            if (release.status() == ReleaseStatus.INVALIDATED) continue;
            Release invalidated = invalidateOne(release, normalizedReason, actorId, now);
            audit.recordSuccess(
                    AuditContext.actor(workspaceId, actorId, request),
                    AuditAction.RELEASE_INVALIDATE,
                    "Release",
                    invalidated.id());
        }
    }

    private Release invalidateOne(Release release, String reason, UUID actorId, OffsetDateTime now) {
        if (release.status() == ReleaseStatus.INVALIDATED) return release;
        Release invalidated = distribution.updateRelease(release.invalidate(actorId, now));
        distribution.invalidateClaims(release.workspaceId(), release.id(), reason, now);
        ReleaseRevision revision = currentRevision(release);
        List<ChannelReceipt> receipts = distribution.listReceipts(release.workspaceId(), release.id(), revision.id());
        Set<String> seen = new LinkedHashSet<>();
        for (ChannelReceipt receipt : receipts) {
            if (receipt.status() != ReceiptStatus.VERIFIED) continue;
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

    private ReleaseDetail detail(Release release) {
        ReleaseRevision revision = currentRevision(release);
        List<ReleaseItem> items = distribution.listItems(release.workspaceId(), revision.id());
        List<ChannelReceipt> receipts = distribution.listReceipts(release.workspaceId(), release.id(), revision.id());
        List<ExternalCopyDisposition> dispositions =
                distribution.listDispositions(release.workspaceId(), release.id(), 0, 100).stream()
                        .toList();
        return new ReleaseDetail(
                release, revision, items, receipts, dispositions, openBlockers(release, OffsetDateTime.now(clock)));
    }

    private ReleaseDetail detailWithoutDispositions(Release release) {
        ReleaseRevision revision = currentRevision(release);
        List<ReleaseItem> items = distribution.listItems(release.workspaceId(), revision.id());
        List<ChannelReceipt> receipts = distribution.listReceipts(release.workspaceId(), release.id(), revision.id());
        return new ReleaseDetail(
                release, revision, items, receipts, List.of(), openBlockers(release, OffsetDateTime.now(clock)));
    }

    private List<String> openBlockers(Release release, OffsetDateTime now) {
        if (release.status() != ReleaseStatus.LOCKED) return List.of();
        ReleaseRevision revision = currentRevision(release);
        List<String> blockers = new ArrayList<>();
        if (!now.isBefore(revision.openUntil())) blockers.add("领取开放窗口已经结束");
        List<ReleaseItem> items = distribution.listItems(release.workspaceId(), revision.id());
        Map<UUID, ChannelReceipt> latest =
                latestReceipts(distribution.listReceipts(release.workspaceId(), release.id(), revision.id()));
        for (ReleaseItem item : items) {
            ChannelReceipt receipt = latest.get(item.id());
            if (receipt == null || receipt.status() != ReceiptStatus.VERIFIED) {
                blockers.add("内容项“" + item.title() + "”缺少最新已核验渠道回执");
            }
            String eligibility = eligibilityProblem(release.workspaceId(), item, revision);
            if (eligibility != null) blockers.add("内容项“" + item.title() + "”" + eligibility);
        }
        return List.copyOf(blockers);
    }

    private Map<UUID, ChannelReceipt> latestReceipts(List<ChannelReceipt> receipts) {
        Map<UUID, ChannelReceipt> latest = new LinkedHashMap<>();
        for (ChannelReceipt receipt : receipts) {
            latest.putIfAbsent(receipt.releaseItemId(), receipt);
        }
        return latest;
    }

    private void validateRelease(
            UUID workspaceId,
            PreparationPlan plan,
            List<ReleaseItemCommand> commands,
            OffsetDateTime openFrom,
            OffsetDateTime openUntil,
            OffsetDateTime now) {
        if (plan.status() != PlanStatus.ACTIVE) {
            throw new ApplicationExceptions.Conflict("只有已启用计划可以创建发布清单");
        }
        if (commands == null || commands.isEmpty() || commands.size() > MAX_RELEASE_ITEMS) {
            throw new ApplicationExceptions.BadRequest("发布清单必须包含 1 至 100 个具体资产版本");
        }
        OffsetDateTime normalizedFrom = utc(openFrom, "开放开始时间");
        OffsetDateTime normalizedUntil = utc(openUntil, "开放结束时间");
        if (!normalizedFrom.isBefore(normalizedUntil)) {
            throw new ApplicationExceptions.BadRequest("开放结束时间必须晚于开始时间");
        }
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

    private List<ReleaseItem> items(
            UUID workspaceId, UUID revisionId, List<ReleaseItemCommand> commands, OffsetDateTime now) {
        List<ReleaseItem> result = new ArrayList<>();
        for (ReleaseItemCommand command : commands) {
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

    private void requireEligibleVersion(AssetVersion version, PreparationPlan plan) {
        if (version.status() != VersionStatus.PUBLISHED) {
            throw new ApplicationExceptions.Conflict("只有当前已正式发布的版本可以锁入发布清单");
        }
        if (version.licenseStatus() != LicenseStatus.VERIFIED
                || !version.content().sourceLicense().covers(plan.publicationScope())) {
            throw new ApplicationExceptions.Conflict("版本来宾许可未核验或未覆盖发布清单完整用途范围");
        }
        for (UUID fileId : version.content().fileIds()) {
            ContentFile file = files.findById(version.workspaceId(), fileId)
                    .orElseThrow(() -> new ApplicationExceptions.NotFound("版本文件不存在"));
            if (file.securityStatus() != SecurityStatus.CLEAN || file.uploadStatus() != UploadStatus.IMPORTED) {
                throw new ApplicationExceptions.Conflict("版本文件必须已确认登记并通过安全检查");
            }
        }
    }

    private String eligibilityProblem(UUID workspaceId, ReleaseItem item, ReleaseRevision revision) {
        var asset = assets.findById(workspaceId, item.assetId()).orElse(null);
        if (asset == null || asset.status() == AssetStatus.WITHDRAWN) return "资产已撤回或不存在";
        AssetVersion version = versions.find(workspaceId, item.assetId(), item.assetVersionId())
                .orElse(null);
        if (version == null) return "版本不存在";
        if (version.status() != VersionStatus.PUBLISHED) return "版本已撤回或不再是正式版本";
        if (version.licenseStatus() != LicenseStatus.VERIFIED
                || !version.content().sourceLicense().covers(revision.publicationScope())) {
            return "许可未核验或不再覆盖清单范围";
        }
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

    private ClaimView claimView(Claim claim) {
        List<ClaimAccessEvent> events = claim.status() == ClaimStatus.ACTIVE
                ? distribution.listClaimEvents(claim.workspaceId(), claim.id(), 0, 100)
                : List.of();
        return claimView(claim, events);
    }

    private ClaimView claimView(Claim claim, List<ClaimAccessEvent> events) {
        Release release = requireRelease(claim.workspaceId(), claim.releaseId());
        ReleaseRevision revision = revisionForClaim(claim, release);
        ReleaseItem item = distribution
                .findItem(claim.workspaceId(), revision.id(), claim.releaseItemId())
                .orElseThrow(() -> new ApplicationExceptions.NotFound("发布清单内容项不存在"));
        String blocked = claimBlockedReason(claim, release, item, revision);
        AssetVersion version =
                version(claim.workspaceId(), claim.assetVersionId()).orElse(null);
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

    private String claimBlockedReason(Claim claim, Release release, ReleaseItem item, ReleaseRevision revision) {
        if (claim.status() != ClaimStatus.ACTIVE) return claim.invalidationReason();
        if (!release.isAvailable()) return "发布清单未开放、已关闭或已失效";
        String eligibility = eligibilityProblem(release.workspaceId(), item, revision);
        return eligibility;
    }

    private ReleaseRevision revisionForClaim(Claim claim, Release release) {
        ReleaseRevision revision = currentRevision(release);
        if (!revision.id().equals(claim.releaseRevisionId())) {
            throw new ApplicationExceptions.Conflict("领取对应的发布清单修订已过期");
        }
        return revision;
    }

    private void requireClaimVisible(WorkspaceContext context, Claim claim) {
        if (!isBroadClaimReader(context.membership()) && !claim.consumerId().equals(context.actorId())) {
            throw new ApplicationExceptions.NotFound("领取记录不存在");
        }
    }

    private boolean isBroadClaimReader(WorkspaceMembership membership) {
        return membership.roles().stream()
                .anyMatch(Set.of(WorkspaceRole.OPERATOR, WorkspaceRole.PUBLISHER, WorkspaceRole.VIEWER)::contains);
    }

    private boolean sameScope(ReleaseRevision revision, PreparationPlan plan) {
        return revision.purpose().equals(plan.purpose())
                && revision.audience().equals(plan.audience())
                && revision.channel().equals(plan.channel())
                && revision.region().equals(plan.region())
                && revision.useFrom().equals(plan.useFrom())
                && revision.useUntil().equals(plan.useUntil());
    }

    private Release requireRelease(UUID workspaceId, UUID releaseId) {
        return distribution
                .findRelease(workspaceId, releaseId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound("发布清单不存在"));
    }

    private Release requireExpectedRelease(UUID workspaceId, UUID releaseId, long expectedVersion) {
        Release release = requireRelease(workspaceId, releaseId);
        if (release.lockVersion() != expectedVersion) {
            throw new ApplicationExceptions.Conflict("发布清单已被修改，请刷新后重试");
        }
        return release;
    }

    private Claim requireClaim(UUID workspaceId, UUID claimId) {
        return distribution
                .findClaim(workspaceId, claimId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound("领取记录不存在"));
    }

    private PreparationPlan requirePlan(UUID workspaceId, UUID planId) {
        return planning.findPlan(workspaceId, planId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound("内容准备计划不存在"));
    }

    private ReleaseRevision currentRevision(Release release) {
        return distribution
                .findRevision(release.workspaceId(), release.id(), release.currentRevisionNo())
                .orElseThrow(() -> new ApplicationExceptions.NotFound("发布清单修订不存在"));
    }

    private List<ReleaseItem> currentItems(Release release) {
        return distribution.listItems(
                release.workspaceId(), currentRevision(release).id());
    }

    private java.util.Optional<AssetVersion> version(UUID workspaceId, UUID versionId) {
        return versions.findByWorkspaceAndId(workspaceId, versionId);
    }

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
        return revision.title().equals(title == null ? "" : title.trim())
                && revision.timezone().equals(timezone == null ? "" : timezone.trim())
                && revision.openFrom().equals(utcOrNull(openFrom))
                && revision.openUntil().equals(utcOrNull(openUntil))
                && revision.note().equals(note == null ? "" : note.trim())
                && Set.copyOf(existingItems).equals(Set.copyOf(requestedItems));
    }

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

    private void record(UUID workspaceId, UUID actorId, AuditAction action, UUID objectId, RequestMetadata request) {
        recordObject(workspaceId, actorId, action, "Release", objectId, request);
    }

    private void recordObject(
            UUID workspaceId,
            UUID actorId,
            AuditAction action,
            String objectType,
            UUID objectId,
            RequestMetadata request) {
        audit.recordSuccess(AuditContext.actor(workspaceId, actorId, request), action, objectType, objectId);
    }

    private void requireRequestKey(UUID requestKey, String label) {
        if (requestKey == null) throw new ApplicationExceptions.BadRequest(label + "幂等键不能为空");
    }

    private void requireReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new ApplicationExceptions.BadRequest("撤回原因不能为空");
        }
    }

    private static OffsetDateTime utc(OffsetDateTime value, String label) {
        if (value == null) throw new ApplicationExceptions.BadRequest(label + "不能为空");
        return value.withOffsetSameInstant(ZoneOffset.UTC);
    }

    private static OffsetDateTime utcOrNull(OffsetDateTime value) {
        return value == null ? null : value.withOffsetSameInstant(ZoneOffset.UTC);
    }
}
