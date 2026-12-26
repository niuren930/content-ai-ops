package com.contentaiops.platform.application.asset;

import com.contentaiops.platform.application.audit.*;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.file.AssetFileApplicationService;
import com.contentaiops.platform.application.file.DownloadedFile;
import com.contentaiops.platform.application.pagination.*;
import com.contentaiops.platform.application.port.out.asset.*;
import com.contentaiops.platform.application.port.out.distribution.ContentInvalidationPort;
import com.contentaiops.platform.application.port.out.file.*;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workspace.*;
import com.contentaiops.platform.domain.asset.*;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.file.*;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AssetVersionApplicationService {
    private final AssetVersionRepository versions;
    private final AssetRepository assets;
    private final AssetFileRepository attachments;
    private final ContentFileRepository files;
    private final WorkspaceRepository workspaces;
    private final WorkspaceAccessService access;
    private final AuditService audit;
    private final AssetFileApplicationService fileAccess;
    private final ContentInvalidationPort distributionInvalidation;
    private final Clock clock;

    public AssetVersionApplicationService(
            AssetVersionRepository versions,
            AssetRepository assets,
            AssetFileRepository attachments,
            ContentFileRepository files,
            WorkspaceRepository workspaces,
            WorkspaceAccessService access,
            AuditService audit,
            AssetFileApplicationService fileAccess,
            ContentInvalidationPort distributionInvalidation,
            Clock clock) {
        this.versions = versions;
        this.assets = assets;
        this.attachments = attachments;
        this.files = files;
        this.workspaces = workspaces;
        this.access = access;
        this.audit = audit;
        this.fileAccess = fileAccess;
        this.distributionInvalidation = distributionInvalidation;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PageResult<AssetVersion> list(
            UUID workspaceId, UUID assetId, PageRequest page, UUID actorId, RequestMetadata request) {
        var context = access.require(workspaceId, actorId, WorkspacePermission.ASSET_READ, request);
        requireAsset(workspaceId, assetId);
        if (ContentScope.restrictedActor(context) != null && !assets.isVisibleTo(workspaceId, assetId, actorId))
            throw new ApplicationExceptions.NotFound("资产不存在");
        return PageResult.fromFetched(
                versions.list(
                        workspaceId, assetId, ContentScope.restrictedActor(context), page.offset(), page.fetchSize()),
                page);
    }

    @Transactional(readOnly = true)
    public PageResult<VersionDecision> decisions(
            UUID workspaceId, UUID assetId, UUID versionId, PageRequest page, UUID actorId, RequestMetadata request) {
        readable(workspaceId, assetId, versionId, actorId, request);
        return PageResult.fromFetched(
                versions.decisions(workspaceId, versionId, page.offset(), page.fetchSize()), page);
    }

    @Transactional(readOnly = true)
    public PageResult<com.contentaiops.platform.domain.workspace.UserReviewer> reviewers(
            UUID workspaceId, UUID assetId, PageRequest page, UUID actorId, RequestMetadata request) {
        var context = access.require(workspaceId, actorId, WorkspacePermission.ASSET_WRITE, request);
        requireAsset(workspaceId, assetId);
        if (ContentScope.restrictedWriter(context) != null && !assets.isOwnedBy(workspaceId, assetId, actorId))
            throw new ApplicationExceptions.NotFound("资产不存在");
        return PageResult.fromFetched(
                workspaces.findReviewers(workspaceId, page.offset(), page.fetchSize()).stream()
                        .map(m -> new com.contentaiops.platform.domain.workspace.UserReviewer(
                                m.userId(), m.displayName()))
                        .toList(),
                page);
    }

    @Transactional
    public AssetVersion create(
            UUID workspaceId,
            UUID assetId,
            UUID requestKey,
            UUID previousVersionId,
            VersionContent content,
            UUID actorId,
            RequestMetadata request) {
        var context = writeContext(workspaceId, assetId, actorId, WorkspacePermission.ASSET_WRITE, request);
        if (requestKey == null || content == null) throw new ApplicationExceptions.BadRequest("版本内容与幂等键不能为空");
        AssetVersion existing =
                versions.findRequest(workspaceId, assetId, actorId, requestKey).orElse(null);
        if (existing != null) {
            if (!existing.content().equals(content)
                    || !Objects.equals(existing.previousVersionId(), previousVersionId)) {
                throw new ApplicationExceptions.Conflict("同一幂等键不能用于不同的版本内容");
            }
            return existing;
        }
        if (previousVersionId != null) {
            AssetVersion previous = find(workspaceId, assetId, previousVersionId);
            requireVisible(previous, context);
        }
        for (UUID fileId : content.fileIds()) {
            AssetFile attachment = attachments
                    .find(workspaceId, assetId, fileId)
                    .orElseThrow(() -> new ApplicationExceptions.NotFound("版本文件不属于当前资产"));
            if (ContentScope.restrictedWriter(context) != null
                    && !attachment.createdBy().equals(actorId)) {
                throw new ApplicationExceptions.Forbidden("只能将本人提交的文件登记为新版本");
            }
            if (Set.of(SecurityStatus.INFECTED, SecurityStatus.SCAN_FAILED)
                    .contains(attachment.file().securityStatus())) {
                throw new ApplicationExceptions.Conflict("隔离或安全检查失败的文件不能确认登记");
            }
        }
        var version = AssetVersion.create(
                workspaceId,
                assetId,
                versions.nextNumber(workspaceId, assetId),
                previousVersionId,
                requestKey,
                content,
                actorId,
                OffsetDateTime.now(clock));
        versions.create(version);
        for (UUID fileId : content.fileIds()) files.markImported(workspaceId, fileId);
        record(version, actorId, AuditAction.VERSION_CREATE, request);
        return version;
    }

    @Transactional
    public AssetVersion submit(
            UUID workspaceId,
            UUID assetId,
            UUID versionId,
            long expectedVersion,
            UUID reviewerId,
            UUID actorId,
            RequestMetadata request) {
        var context = writeContext(workspaceId, assetId, actorId, WorkspacePermission.ASSET_WRITE, request);
        AssetVersion current = current(workspaceId, assetId, versionId, expectedVersion);
        if (!current.createdBy().equals(actorId)
                && !context.membership().roles().contains(WorkspaceRole.OPERATOR)) {
            throw new ApplicationExceptions.Forbidden("只能送审本人制作或获运营管理授权的稿件");
        }
        boolean reviewerAvailable = workspaces
                .findMembership(workspaceId, reviewerId)
                .filter(m -> m.allows(WorkspacePermission.ASSET_REVIEW))
                .isPresent();
        if (!reviewerAvailable) throw new ApplicationExceptions.BadRequest("审核人必须是本空间有效且具有审核权的成员");
        return save(current.submit(reviewerId), actorId, AuditAction.VERSION_SUBMIT, request);
    }

    @Transactional
    public AssetVersion review(
            UUID workspaceId,
            UUID assetId,
            UUID versionId,
            long expectedVersion,
            boolean approved,
            String reason,
            Map<String, Boolean> checks,
            UUID actorId,
            RequestMetadata request) {
        writeContext(workspaceId, assetId, actorId, WorkspacePermission.ASSET_REVIEW, request);
        requireReason(reason);
        AssetVersion current = current(workspaceId, assetId, versionId, expectedVersion);
        if (!actorId.equals(current.reviewerId()) || actorId.equals(current.createdBy())) {
            audit.recordDenied(
                    AuditContext.actor(workspaceId, actorId, request),
                    AuditAction.VERSION_REVIEW,
                    "AssetVersion",
                    versionId);
            throw new ApplicationExceptions.Forbidden("只能审核分派给自己且不是本人制作的稿件");
        }
        AssetVersion result =
                save(current.review(actorId, approved, reason, checks), actorId, AuditAction.VERSION_REVIEW, request);
        decision(result, actorId, approved ? "APPROVED" : "CHANGES_REQUESTED", reason, checks);
        return result;
    }

    @Transactional
    public AssetVersion verifyLicense(
            UUID workspaceId,
            UUID assetId,
            UUID versionId,
            long expectedVersion,
            LicenseStatus status,
            String reason,
            UUID actorId,
            RequestMetadata request) {
        workspaces.lockQualification(workspaceId);
        writeContext(workspaceId, assetId, actorId, WorkspacePermission.ASSET_PUBLISH, request);
        requireReason(reason);
        AssetVersion result = save(
                current(workspaceId, assetId, versionId, expectedVersion).verifyLicense(status),
                actorId,
                AuditAction.LICENSE_VERIFY,
                request);
        decision(result, actorId, "LICENSE_" + status.name(), reason, Map.of());
        if (status == LicenseStatus.REVOKED || status == LicenseStatus.DENIED)
            versions.clearCurrent(workspaceId, assetId, versionId);
        if (status == LicenseStatus.REVOKED || status == LicenseStatus.DENIED) {
            distributionInvalidation.invalidateContent(
                    workspaceId, versionId, "版本许可状态变更为 " + status.name(), actorId, request, OffsetDateTime.now(clock));
        }
        return result;
    }

    @Transactional
    public AssetVersion publish(
            UUID workspaceId,
            UUID assetId,
            UUID versionId,
            long expectedVersion,
            PublicationScope scope,
            UUID actorId,
            RequestMetadata request) {
        workspaces.lockQualification(workspaceId);
        writeContext(workspaceId, assetId, actorId, WorkspacePermission.ASSET_PUBLISH, request);
        AssetVersion current = current(workspaceId, assetId, versionId, expectedVersion);
        AssetVersion published = current.publish(scope, OffsetDateTime.now(clock));
        for (UUID fileId : current.content().fileIds()) {
            ContentFile file =
                    files.findById(workspaceId, fileId).orElseThrow(() -> new ApplicationExceptions.NotFound("文件不存在"));
            if (file.uploadStatus() != UploadStatus.IMPORTED || file.securityStatus() != SecurityStatus.CLEAN) {
                throw new ApplicationExceptions.Conflict("文件必须已确认登记并通过安全检查，才能发布");
            }
        }
        AssetVersion result = save(published, actorId, AuditAction.VERSION_PUBLISH, request);
        versions.setCurrent(workspaceId, assetId, versionId);
        return result;
    }

    @Transactional
    public AssetVersion withdraw(
            UUID workspaceId,
            UUID assetId,
            UUID versionId,
            long expectedVersion,
            String reason,
            UUID actorId,
            RequestMetadata request) {
        workspaces.lockQualification(workspaceId);
        writeContext(workspaceId, assetId, actorId, WorkspacePermission.ASSET_WITHDRAW, request);
        requireReason(reason);
        AssetVersion result = save(
                current(workspaceId, assetId, versionId, expectedVersion).withdraw(),
                actorId,
                AuditAction.VERSION_WITHDRAW,
                request);
        versions.clearCurrent(workspaceId, assetId, versionId);
        decision(result, actorId, "WITHDRAWN", reason, Map.of());
        distributionInvalidation.invalidateContent(
                workspaceId, versionId, "内容版本已撤回：" + reason.trim(), actorId, request, OffsetDateTime.now(clock));
        return result;
    }

    @Transactional(readOnly = true)
    public DownloadedFile download(
            UUID workspaceId, UUID assetId, UUID versionId, UUID fileId, UUID actorId, RequestMetadata request) {
        AssetVersion version = readable(workspaceId, assetId, versionId, actorId, request);
        if (!version.content().fileIds().contains(fileId)) throw new ApplicationExceptions.NotFound("版本文件不存在");
        if (requireAsset(workspaceId, assetId).status() == AssetStatus.WITHDRAWN
                || version.status() == VersionStatus.WITHDRAWN
                || Set.of(LicenseStatus.REVOKED, LicenseStatus.DENIED).contains(version.licenseStatus())
                || (version.status() == VersionStatus.PUBLISHED
                        && (version.licenseStatus() != LicenseStatus.VERIFIED
                                || !version.content().sourceLicense().validAt(OffsetDateTime.now(clock))))) {
            audit.recordDenied(
                    AuditContext.actor(workspaceId, actorId, request),
                    AuditAction.FILE_DOWNLOAD,
                    "AssetVersion",
                    versionId);
            throw new ApplicationExceptions.Forbidden("版本已撤回或许可不允许访问");
        }
        return fileAccess.download(workspaceId, fileId, actorId, request);
    }

    private WorkspaceContext writeContext(
            UUID workspaceId, UUID assetId, UUID actorId, WorkspacePermission permission, RequestMetadata request) {
        access.require(workspaceId, actorId, permission, request);
        versions.lockAsset(workspaceId, assetId);
        var context = access.require(workspaceId, actorId, permission, request);
        if (requireAsset(workspaceId, assetId).status() == AssetStatus.WITHDRAWN)
            throw new ApplicationExceptions.Conflict("资产已撤回，不能继续版本业务写入");
        if (permission == WorkspacePermission.ASSET_WRITE
                && ContentScope.restrictedWriter(context) != null
                && !assets.isOwnedBy(workspaceId, assetId, actorId)) throw new ApplicationExceptions.NotFound("资产不存在");
        return context;
    }

    private AssetVersion readable(
            UUID workspaceId, UUID assetId, UUID versionId, UUID actorId, RequestMetadata request) {
        var context = access.require(workspaceId, actorId, WorkspacePermission.ASSET_READ, request);
        AssetVersion version = find(workspaceId, assetId, versionId);
        requireVisible(version, context);
        return version;
    }

    private void requireVisible(AssetVersion version, WorkspaceContext context) {
        if (ContentScope.restrictedActor(context) != null
                && !version.createdBy().equals(context.actorId())
                && !context.actorId().equals(version.reviewerId())) {
            throw new ApplicationExceptions.NotFound("版本不存在");
        }
    }

    private Asset requireAsset(UUID workspaceId, UUID assetId) {
        return assets.findById(workspaceId, assetId).orElseThrow(() -> new ApplicationExceptions.NotFound("资产不存在"));
    }

    private AssetVersion find(UUID workspaceId, UUID assetId, UUID versionId) {
        return versions.find(workspaceId, assetId, versionId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound("版本不存在"));
    }

    private AssetVersion current(UUID workspaceId, UUID assetId, UUID versionId, long expected) {
        AssetVersion v = find(workspaceId, assetId, versionId);
        if (v.lockVersion() != expected) throw new ApplicationExceptions.Conflict("版本已变更，请刷新后重试");
        return v;
    }

    private AssetVersion save(AssetVersion version, UUID actorId, AuditAction action, RequestMetadata request) {
        versions.update(version);
        record(version, actorId, action, request);
        return version;
    }

    private void record(AssetVersion version, UUID actorId, AuditAction action, RequestMetadata request) {
        audit.recordSuccess(
                AuditContext.actor(version.workspaceId(), actorId, request), action, "AssetVersion", version.id());
    }

    private void requireReason(String reason) {
        if (reason == null || reason.isBlank() || reason.length() > 1000)
            throw new ApplicationExceptions.BadRequest("操作原因不能为空且不能超过 1000 个字符");
    }

    private void decision(
            AssetVersion version, UUID actorId, String decision, String reason, Map<String, Boolean> checks) {
        versions.appendDecision(new VersionDecision(
                UUID.randomUUID(),
                version.workspaceId(),
                version.id(),
                actorId,
                decision,
                reason == null ? "" : reason.trim(),
                OffsetDateTime.now(clock),
                checks));
    }
}
