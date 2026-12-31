package com.contentaiops.platform.application.file;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.pagination.PageResult;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.application.port.out.file.AssetFileRepository;
import com.contentaiops.platform.application.port.out.file.ContentFileRepository;
import com.contentaiops.platform.application.port.out.file.FileStorage;
import com.contentaiops.platform.application.port.out.processing.OutboxEventRepository;
import com.contentaiops.platform.application.workspace.ContentScope;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.application.workspace.WorkspaceContext;
import com.contentaiops.platform.domain.asset.Asset;
import com.contentaiops.platform.domain.asset.AssetStatus;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.file.AssetFile;
import com.contentaiops.platform.domain.file.ContentFile;
import com.contentaiops.platform.domain.file.SecurityStatus;
import com.contentaiops.platform.domain.processing.OutboxEvent;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 编排文件上传、资产关联、列表与下载用例，集中处理租户边界、去重和审计。 */
@Service
public class AssetFileApplicationService {

    private final ContentFileRepository files;
    private final AssetFileRepository assetFiles;
    private final OutboxEventRepository outbox;
    private final AssetRepository assets;
    private final FileStorage storage;
    private final WorkspaceAccessService access;
    private final AuditService audit;
    private final Clock clock;
    private final FileIntakeService intake;

    /** 创建文件应用服务并注入仓储、存储、权限、审计与上传策略。 */
    public AssetFileApplicationService(
            ContentFileRepository files,
            AssetFileRepository assetFiles,
            OutboxEventRepository outbox,
            AssetRepository assets,
            FileStorage storage,
            WorkspaceAccessService access,
            AuditService audit,
            Clock clock,
            FileIntakeService intake) {
        this.files = files;
        this.assetFiles = assetFiles;
        this.outbox = outbox;
        this.assets = assets;
        this.storage = storage;
        this.access = access;
        this.audit = audit;
        this.clock = clock;
        this.intake = intake;
    }

    /** 上传文件并幂等关联到工作空间内的资产；相同摘要仅保存一份工作空间级文件对象。 */
    @Transactional
    public AssetFile upload(
            UUID workspaceId, UUID assetId, FileUploadCommand command, UUID actorId, RequestMetadata request) {
        try (InputStream content = command.content()) {
            return uploadWithContent(workspaceId, assetId, command, content, actorId, request);
        } catch (IOException exception) {
            throw new ApplicationExceptions.StorageFailure(ErrorMessages.FILE_STORAGE_FAILED, exception);
        }
    }

    /** 在调用方已取得上传流所有权的前提下执行权限、校验、暂存、去重和关联。 */
    private AssetFile uploadWithContent(
            UUID workspaceId,
            UUID assetId,
            FileUploadCommand command,
            InputStream content,
            UUID actorId,
            RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        Asset asset = requireAsset(context.workspaceId(), assetId);
        if (ContentScope.restrictedFileWriter(context) != null && !assets.isOwnedBy(workspaceId, assetId, actorId)) {
            throw new ApplicationExceptions.NotFound(ErrorMessages.ASSET_NOT_FOUND);
        }
        if (asset.status() != AssetStatus.DRAFT) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.ASSET_FILES_IMMUTABLE);
        }
        try (var staged = intake.inspect(workspaceId, command, phase -> {}, () -> false)) {
            if (!staged.passed()) throw new ApplicationExceptions.BadRequest(staged.failureReason());
            ContentFile file = intake.store(workspaceId, staged, request).file();
            OffsetDateTime now = OffsetDateTime.now(clock);
            AssetFile attachment = assetFiles.createOrGet(
                    AssetFile.create(context.workspaceId(), assetId, file, context.actorId(), now));
            audit.recordSuccess(
                    AuditContext.actor(workspaceId, actorId, request),
                    AuditAction.FILE_UPLOAD,
                    "FileObject",
                    file.id());
            return attachment;
        }
    }

    /** 将已暂存文件关联到草稿资产；供独立上传任务确认复用，保持相同权限、隔离与审计约束。 */
    @Transactional
    public AssetFile attachExistingFile(
            UUID workspaceId, UUID assetId, UUID fileId, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        files.lockForUse(workspaceId, fileId);
        Asset asset = requireAsset(context.workspaceId(), assetId);
        if (ContentScope.restrictedFileWriter(context) != null && !assets.isOwnedBy(workspaceId, assetId, actorId)) {
            throw new ApplicationExceptions.NotFound(ErrorMessages.ASSET_NOT_FOUND);
        }
        if (asset.status() != AssetStatus.DRAFT) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.ASSET_FILES_IMMUTABLE);
        }
        ContentFile file = files.findById(context.workspaceId(), fileId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.FILE_NOT_FOUND));
        if (file.lifecycleStatus() != com.contentaiops.platform.domain.file.FileLifecycleStatus.ACTIVE)
            throw new ApplicationExceptions.Conflict("文件已归档或物理清理，请先恢复可用文件");
        if (file.securityStatus() == SecurityStatus.INFECTED) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.FILE_QUARANTINED);
        }
        if (file.securityStatus() == SecurityStatus.SCAN_FAILED) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.FILE_SCAN_FAILED_BLOCKED);
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        AssetFile attachment =
                assetFiles.createOrGet(AssetFile.create(context.workspaceId(), assetId, file, context.actorId(), now));
        // 暂存上传已登记扫描事件。只关联已扫描通过的原件时保留关联审计，避免重复投递阻塞后续扫描。
        if (file.securityStatus() != SecurityStatus.CLEAN) {
            outbox.append(OutboxEvent.fileUploaded(context.workspaceId(), file.id(), now));
        }
        audit.recordSuccess(
                AuditContext.actor(context.workspaceId(), context.actorId(), request),
                AuditAction.FILE_UPLOAD,
                "FileObject",
                file.id());
        return attachment;
    }

    /** 文件列表与成功审计共用事务，避免并发读取占满连接后还需借用第二条连接。 */
    @Transactional
    public PageResult<AssetFile> list(
            UUID workspaceId, UUID assetId, PageRequest page, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FILE_READ, request);
        if (requireAsset(context.workspaceId(), assetId).status() == AssetStatus.WITHDRAWN) {
            audit.recordDenied(
                    AuditContext.actor(context.workspaceId(), context.actorId(), request),
                    AuditAction.FILE_LIST,
                    "Asset",
                    assetId);
            throw new ApplicationExceptions.Forbidden(ErrorMessages.ASSET_WITHDRAWN);
        }
        if (ContentScope.restrictedReader(context, WorkspacePermission.FILE_READ) != null
                && !assets.isVisibleTo(workspaceId, assetId, actorId))
            throw new ApplicationExceptions.NotFound(ErrorMessages.ASSET_NOT_FOUND);
        if (assetFiles.isWorkOrderStagingAsset(workspaceId, assetId)
                && !context.membership().roles().contains(WorkspaceRole.OPERATOR)
                && !assets.isOwnedBy(workspaceId, assetId, actorId)) {
            throw new ApplicationExceptions.NotFound(ErrorMessages.ASSET_NOT_FOUND);
        }
        var fetched = ContentScope.restrictedReader(context, WorkspacePermission.FILE_READ) == null
                ? assetFiles.findByAsset(context.workspaceId(), assetId, page.offset(), page.fetchSize())
                : assetFiles.findVisibleByAsset(workspaceId, assetId, actorId, page.offset(), page.fetchSize());
        audit.recordSuccess(
                AuditContext.actor(context.workspaceId(), context.actorId(), request),
                AuditAction.FILE_LIST,
                "Asset",
                assetId);
        return PageResult.fromFetched(fetched, page);
    }

    /** 在事务外打开对象，避免慢盘长期占用连接。交付流前复核等待期间可能变化的授权和文件状态。 */
    public DownloadedFile download(UUID workspaceId, UUID fileId, UUID actorId, RequestMetadata request) {
        return download(workspaceId, fileId, actorId, request, () -> {});
    }

    /** 精确版本入口额外复查版本和许可，禁止共享文件的其他有效关联替代指定版本资格。 */
    public DownloadedFile download(
            UUID workspaceId, UUID fileId, UUID actorId, RequestMetadata request, Runnable recheckVersion) {
        ContentFile file = requireDownload(workspaceId, fileId, actorId, request);
        return DownloadedFile.open(storage, file, ErrorMessages.FILE_CONTENT_UNAVAILABLE, () -> {
            recheckVersion.run();
            DownloadedFile.requireSameObject(file, requireDownload(workspaceId, fileId, actorId, request));
            audit.recordReadSuccess(
                    AuditContext.actor(workspaceId, actorId, request), AuditAction.FILE_DOWNLOAD, "FileObject", fileId);
        });
    }

    /** 下载前后执行相同的空间、文件扫描和有效关联检查。 */
    private ContentFile requireDownload(UUID workspaceId, UUID fileId, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FILE_READ, request);
        ContentFile file = files.findById(context.workspaceId(), fileId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.FILE_NOT_FOUND));
        FileDownloadPolicy.ASSET.requireClean(file);
        if (!assetFiles.hasActiveAsset(context.workspaceId(), fileId)
                || (ContentScope.restrictedReader(context, WorkspacePermission.FILE_READ) != null
                        && !assetFiles.hasAccessibleAsset(workspaceId, fileId, actorId))) {
            audit.recordDenied(
                    AuditContext.actor(context.workspaceId(), context.actorId(), request),
                    AuditAction.FILE_DOWNLOAD,
                    "FileObject",
                    fileId);
            throw new ApplicationExceptions.Forbidden(ErrorMessages.FILE_ACCESS_UNAVAILABLE);
        }
        return file;
    }

    /** 按工作空间查询资产身份。 */
    private Asset requireAsset(UUID workspaceId, UUID assetId) {
        return assets.findById(workspaceId, assetId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.ASSET_NOT_FOUND));
    }
}
