package com.contentaiops.platform.application.asset;

import com.contentaiops.platform.application.audit.*;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.extension.IndustryQuality;
import com.contentaiops.platform.application.extension.IndustryQuality.Stage;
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
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 编排资产版本的创建、送审、审核、许可核验、发布、撤回和下载用例。 */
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
    /** 采纳整理结果时按同一事务复核来源。 */
    private final MetadataAdviceService advice;
    /** 行业规则按登记时的版本执行。 */
    private final IndustryQuality quality;

    /** 创建版本应用服务并注入版本、资产、文件、权限、审计、分发失效与时钟依赖。 */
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
            Clock clock,
            MetadataAdviceService advice,
            IndustryQuality quality) {
        this.quality = quality;
        this.advice = advice;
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

    /** 分页查询资产版本列表，受范围限制的角色只能看到自己制作或审核的版本。 */
    @Transactional(readOnly = true)
    public PageResult<AssetVersion> list(
            UUID workspaceId, UUID assetId, PageRequest page, UUID actorId, RequestMetadata request) {
        // 校验资产读取权限与资产存在性，并隐藏不可见的资产
        var context = access.require(workspaceId, actorId, WorkspacePermission.ASSET_READ, request);
        requireAsset(workspaceId, assetId);
        if (ContentScope.restrictedActor(context) != null && !assets.isVisibleTo(workspaceId, assetId, actorId))
            throw new ApplicationExceptions.NotFound("资产不存在");
        return PageResult.fromFetched(
                versions.list(
                        workspaceId, assetId, ContentScope.restrictedActor(context), page.offset(), page.fetchSize()),
                page);
    }

    /** 从站内提醒定位具体版本，仍要求资产和版本分别满足可见范围。 */
    @Transactional(readOnly = true)
    public AssetVersion detail(UUID workspaceId, UUID assetId, UUID versionId, UUID actorId, RequestMetadata request) {
        AssetVersion version = readable(workspaceId, assetId, versionId, actorId, request);
        requireAsset(workspaceId, assetId);
        if (assets.isWorkOrderStaging(workspaceId, assetId)) throw new ApplicationExceptions.NotFound("版本不存在");
        return version;
    }

    /** 只允许能读取该资产版本的主体核对历史专业检查。 */
    @Transactional(readOnly = true)
    public List<IndustryQuality.History> qualityHistory(
            UUID ws, UUID asset, UUID version, UUID actor, RequestMetadata request) {
        detail(ws, asset, version, actor, request);
        return quality.history(ws, version);
    }

    /** 分页查询指定版本的审核、许可核验与撤回等处理决定记录。 */
    @Transactional(readOnly = true)
    public PageResult<VersionDecision> decisions(
            UUID workspaceId, UUID assetId, UUID versionId, PageRequest page, UUID actorId, RequestMetadata request) {
        readable(workspaceId, assetId, versionId, actorId, request);
        return PageResult.fromFetched(
                versions.decisions(workspaceId, versionId, page.offset(), page.fetchSize()), page);
    }

    /** 分页查询可指派的审核人列表，仅对具备该资产制作权限的成员开放。 */
    @Transactional(readOnly = true)
    public PageResult<com.contentaiops.platform.domain.workspace.UserReviewer> reviewers(
            UUID workspaceId, UUID assetId, PageRequest page, UUID actorId, RequestMetadata request) {
        // 需具备资产写入权限；受制作范围限制的角色只能查询本人资产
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

    /** 基于指定文件与内容创建资产版本，通过幂等键保证重复请求返回同一版本。 */
    @Transactional
    public AssetVersion create(
            UUID workspaceId,
            UUID assetId,
            UUID requestKey,
            UUID previousVersionId,
            VersionContent content,
            UUID actorId,
            RequestMetadata request) {
        // 校验写权限、资产状态与制作范围，并锁定资产串行化版本创建
        var context = writeContext(workspaceId, assetId, actorId, WorkspacePermission.ASSET_WRITE, request);
        if (requestKey == null || content == null) throw new ApplicationExceptions.BadRequest("版本内容与幂等键不能为空");
        // 幂等检查：同一幂等键仅允许重放完全相同的创建请求
        AssetVersion existing =
                versions.findRequest(workspaceId, assetId, actorId, requestKey).orElse(null);
        if (existing != null) {
            // 跨配置修订重放只按原版本的规则解释，不读取当前已停用或已变更的定义。
            boolean identical;
            try {
                identical = Objects.equals(existing.content().bindingEpoch(), content.bindingEpoch())
                        && existing.content()
                                .equals(content.governedBy(existing.content().typeRule()));
            } catch (IllegalArgumentException mismatch) {
                // 换了类型或去掉必填字段同样属于同键异参，保持原有冲突语义。
                identical = false;
            }
            if (!identical || !Objects.equals(existing.previousVersionId(), previousVersionId)) {
                throw new ApplicationExceptions.Conflict("同一幂等键不能用于不同的版本内容");
            }
            return existing;
        }
        var rule = workspaces.contentType(workspaceId, content.typeCode()).orElse(null);
        quality.validateRegistration(workspaceId, assetId, content, rule);
        content = content.governedBy(rule);
        // 若声明前置版本，则校验其存在且对当前操作人可见
        if (previousVersionId != null) {
            AssetVersion previous = find(workspaceId, assetId, previousVersionId);
            requireVisible(previous, context);
        }
        // 校验引用的文件均属于当前资产、受范围限制者只能使用本人上传文件且不含隔离/扫描失败文件
        for (UUID fileId : content.fileIds()) {
            AssetFile attachment = attachments
                    .find(workspaceId, assetId, fileId)
                    .orElseThrow(() -> new ApplicationExceptions.NotFound("版本文件不属于当前资产"));
            if (ContentScope.restrictedWriter(context) != null
                    && !attachment.createdBy().equals(actorId)) {
                throw new ApplicationExceptions.Forbidden("只能将本人提交的文件登记为新版本");
            }
            if (attachment.file().lifecycleStatus() != com.contentaiops.platform.domain.file.FileLifecycleStatus.ACTIVE)
                throw new ApplicationExceptions.Conflict("已归档或物理清理的文件不能创建版本或提交稿件");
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
        quality.bind(version);
        if (content.suggestionId() != null) advice.adopt(version, actorId, request);
        // 版本确认登记后同步标记文件为已导入，并记录创建审计
        for (UUID fileId : content.fileIds()) files.markImported(workspaceId, fileId);
        record(version, actorId, AuditAction.VERSION_CREATE, request);
        return version;
    }

    /** 将草稿版本送交指定审核人，校验操作人归属与审核人资格。 */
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
        // 仅制作人或运营角色可送审，避免越权提交他人稿件
        if (!current.createdBy().equals(actorId) && ContentScope.restrictedWriter(context) != null) {
            throw new ApplicationExceptions.Forbidden("只能送审本人制作或获运营管理授权的稿件");
        }
        // 审核人必须是本空间有效成员并具备资产审核权限
        boolean reviewerAvailable = workspaces
                .findMembership(workspaceId, reviewerId)
                .filter(m -> m.allows(WorkspacePermission.ASSET_REVIEW))
                .isPresent();
        if (!reviewerAvailable) throw new ApplicationExceptions.BadRequest("审核人必须是本空间有效且具有审核权的成员");
        var submitted = current.submit(reviewerId);
        quality.version(current, Stage.SUBMIT, actorId, request);
        return save(submitted, actorId, AuditAction.VERSION_SUBMIT, request);
    }

    /** 审核人处理被分派的版本，记录通过或要求修改的审核决定。 */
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
        // 校验审核权限、原因必填与乐观锁版本
        writeContext(workspaceId, assetId, actorId, WorkspacePermission.ASSET_REVIEW, request);
        requireReason(reason);
        AssetVersion current = current(workspaceId, assetId, versionId, expectedVersion);
        // 仅允许被指派的审核人操作，且禁止自审自校
        if (!actorId.equals(current.reviewerId()) || actorId.equals(current.createdBy())) {
            audit.recordDenied(
                    AuditContext.actor(workspaceId, actorId, request),
                    AuditAction.VERSION_REVIEW,
                    "AssetVersion",
                    versionId);
            throw new ApplicationExceptions.Forbidden("只能审核分派给自己且不是本人制作的稿件");
        }
        var reviewed = current.review(actorId, approved, reason, checks);
        if (approved) quality.version(current, Stage.APPROVE, actorId, request);
        AssetVersion result = save(reviewed, actorId, AuditAction.VERSION_REVIEW, request);
        // 追加审核决定时间线，供后续追溯
        decision(result, actorId, approved ? "APPROVED" : "CHANGES_REQUESTED", reason, checks);
        return result;
    }

    /** 核验或撤销版本许可状态，许可失效时取消当前版本并触发分发内容失效。 */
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
        // 锁定空间资格并校验发布权限，避免与发布/撤回并发
        workspaces.lockQualification(workspaceId);
        writeContext(workspaceId, assetId, actorId, WorkspacePermission.ASSET_PUBLISH, request);
        requireReason(reason);
        AssetVersion result = save(
                current(workspaceId, assetId, versionId, expectedVersion).verifyLicense(status),
                actorId,
                AuditAction.LICENSE_VERIFY,
                request);
        decision(result, actorId, "LICENSE_" + status.name(), reason, Map.of());
        // 许可被撤销或拒绝时，清除当前版本标记并通知分发侧内容失效
        if (status == LicenseStatus.REVOKED || status == LicenseStatus.DENIED)
            versions.clearCurrent(workspaceId, assetId, versionId);
        if (status == LicenseStatus.REVOKED || status == LicenseStatus.DENIED) {
            distributionInvalidation.invalidateContent(
                    workspaceId, versionId, "版本许可状态变更为 " + status.name(), actorId, request, OffsetDateTime.now(clock));
        }
        return result;
    }

    /** 发布版本并将其设为资产当前版本，发布前校验全部文件已完成导入且安全检查通过。 */
    @Transactional
    public AssetVersion publish(
            UUID workspaceId,
            UUID assetId,
            UUID versionId,
            long expectedVersion,
            PublicationScope scope,
            UUID actorId,
            RequestMetadata request) {
        // 锁定空间资格并校验发布权限与版本乐观锁
        workspaces.lockQualification(workspaceId);
        writeContext(workspaceId, assetId, actorId, WorkspacePermission.ASSET_PUBLISH, request);
        AssetVersion current = current(workspaceId, assetId, versionId, expectedVersion);
        AssetVersion published = current.publish(scope, OffsetDateTime.now(clock));
        // 逐文件核对上传状态与安全扫描结果，未通过则拒绝发布
        for (UUID fileId : current.content().fileIds()) {
            ContentFile file =
                    files.findById(workspaceId, fileId).orElseThrow(() -> new ApplicationExceptions.NotFound("文件不存在"));
            if (!file.isReadyForPublication()) {
                throw new ApplicationExceptions.Conflict("文件必须已确认登记并通过安全检查，才能发布");
            }
        }
        quality.version(current, Stage.PUBLISH, actorId, request);
        AssetVersion result = save(published, actorId, AuditAction.VERSION_PUBLISH, request);
        // 发布成功后更新资产当前版本指针
        versions.setCurrent(workspaceId, assetId, versionId);
        return result;
    }

    /** 撤回版本并记录原因，同时清除当前版本标记并触发分发内容失效。 */
    @Transactional
    public AssetVersion withdraw(
            UUID workspaceId,
            UUID assetId,
            UUID versionId,
            long expectedVersion,
            String reason,
            UUID actorId,
            RequestMetadata request) {
        // 锁定空间资格并校验撤回权限、原因与版本乐观锁
        workspaces.lockQualification(workspaceId);
        writeContext(workspaceId, assetId, actorId, WorkspacePermission.ASSET_WITHDRAW, request);
        requireReason(reason);
        AssetVersion result = save(
                current(workspaceId, assetId, versionId, expectedVersion).withdraw(),
                actorId,
                AuditAction.VERSION_WITHDRAW,
                request);
        // 清除当前版本指针、追加撤回决定并通知分发侧失效
        versions.clearCurrent(workspaceId, assetId, versionId);
        decision(result, actorId, "WITHDRAWN", reason, Map.of());
        distributionInvalidation.invalidateContent(
                workspaceId, versionId, "内容版本已撤回：" + reason.trim(), actorId, request, OffsetDateTime.now(clock));
        return result;
    }

    /** 下载版本关联的指定文件，校验资产、版本与许可状态是否允许访问。 */
    public DownloadedFile download(
            UUID workspaceId, UUID assetId, UUID versionId, UUID fileId, UUID actorId, RequestMetadata request) {
        requireDownload(workspaceId, assetId, versionId, fileId, actorId, request);
        return fileAccess.download(
                workspaceId,
                fileId,
                actorId,
                request,
                () -> requireDownload(workspaceId, assetId, versionId, fileId, actorId, request));
    }

    /** 首次授权和存储等待后的复查均按当前版本许可、可见范围与撤回状态判断。 */
    private void requireDownload(
            UUID workspaceId, UUID assetId, UUID versionId, UUID fileId, UUID actorId, RequestMetadata request) {
        AssetVersion version = readable(workspaceId, assetId, versionId, actorId, request);
        // 文件必须是该版本声明的内容文件之一
        if (!version.content().fileIds().contains(fileId)) throw new ApplicationExceptions.NotFound("版本文件不存在");
        // 资产或版本已撤回、许可被撤销/拒绝，或已发布版本许可未核验/授权已过期时禁止下载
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
    }

    /** 版本写操作统一入口：校验权限、锁定资产、复查权限并校验资产状态与制作范围。 */
    private WorkspaceContext writeContext(
            UUID workspaceId, UUID assetId, UUID actorId, WorkspacePermission permission, RequestMetadata request) {
        access.require(workspaceId, actorId, permission, request);
        // 行业配置和业务动作遵循空间、资产的锁顺序，等待后重新鉴权。
        if (permission == WorkspacePermission.ASSET_WRITE || permission == WorkspacePermission.ASSET_REVIEW)
            workspaces.lockQualification(workspaceId);
        // 锁定资产行以串行化同一资产的版本变更，并在锁内复查权限
        versions.lockAsset(workspaceId, assetId);
        var context = access.require(workspaceId, actorId, permission, request);
        // 已撤回资产禁止继续版本写入
        if (requireAsset(workspaceId, assetId).status() == AssetStatus.WITHDRAWN)
            throw new ApplicationExceptions.Conflict("资产已撤回，不能继续版本业务写入");
        // 受制作范围限制的角色只能写入本人资产，不存在时统一返回 404
        if (permission == WorkspacePermission.ASSET_WRITE
                && ContentScope.restrictedWriter(context) != null
                && !assets.isOwnedBy(workspaceId, assetId, actorId)) throw new ApplicationExceptions.NotFound("资产不存在");
        return context;
    }

    /** 校验读权限、版本存在性及可见范围后返回版本。 */
    private AssetVersion readable(
            UUID workspaceId, UUID assetId, UUID versionId, UUID actorId, RequestMetadata request) {
        var context = access.require(workspaceId, actorId, WorkspacePermission.ASSET_READ, request);
        AssetVersion version = find(workspaceId, assetId, versionId);
        requireVisible(version, context);
        return version;
    }

    /** 受范围限制的读取者仅能访问自己制作或被指派审核的版本，其余按不存在处理。 */
    private void requireVisible(AssetVersion version, WorkspaceContext context) {
        if (ContentScope.restrictedActor(context) != null
                && !version.createdBy().equals(context.actorId())
                && !context.actorId().equals(version.reviewerId())) {
            throw new ApplicationExceptions.NotFound("版本不存在");
        }
    }

    /** 按工作空间与资产 ID 查询资产，不存在时抛出 404。 */
    private Asset requireAsset(UUID workspaceId, UUID assetId) {
        return assets.findById(workspaceId, assetId).orElseThrow(() -> new ApplicationExceptions.NotFound("资产不存在"));
    }

    /** 按工作空间、资产与版本 ID 查询版本，不存在时抛出 404。 */
    private AssetVersion find(UUID workspaceId, UUID assetId, UUID versionId) {
        return versions.find(workspaceId, assetId, versionId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound("版本不存在"));
    }

    /** 查询版本并校验乐观锁版本号，不一致时提示刷新重试。 */
    private AssetVersion current(UUID workspaceId, UUID assetId, UUID versionId, long expected) {
        AssetVersion v = find(workspaceId, assetId, versionId);
        if (v.lockVersion() != expected) throw new ApplicationExceptions.Conflict("版本已变更，请刷新后重试");
        return v;
    }

    /** 持久化版本状态变更并记录对应成功审计。 */
    private AssetVersion save(AssetVersion version, UUID actorId, AuditAction action, RequestMetadata request) {
        versions.update(version);
        record(version, actorId, action, request);
        return version;
    }

    /** 记录版本操作成功审计，绑定工作空间、操作人与版本 ID。 */
    private void record(AssetVersion version, UUID actorId, AuditAction action, RequestMetadata request) {
        audit.recordSuccess(
                AuditContext.actor(version.workspaceId(), actorId, request), action, "AssetVersion", version.id());
    }

    /** 校验操作原因必填且长度不超过 1000 个字符。 */
    private void requireReason(String reason) {
        if (reason == null || reason.isBlank() || reason.length() > 1000)
            throw new ApplicationExceptions.BadRequest("操作原因不能为空且不能超过 1000 个字符");
    }

    /** 追加版本处理决定记录，保留审核/许可/撤回结论、原因与检查项快照。 */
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
