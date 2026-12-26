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
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 编排文件上传、资产关联、列表与下载用例，集中处理租户边界、去重和审计。 */
@Service
public class AssetFileApplicationService {
    private static final int COPY_BUFFER_SIZE = 8192;

    private final ContentFileRepository files;
    private final AssetFileRepository assetFiles;
    private final OutboxEventRepository outbox;
    private final AssetRepository assets;
    private final FileStorage storage;
    private final WorkspaceAccessService access;
    private final AuditService audit;
    private final FileUploadPolicy policy;
    private final Clock clock;

    /** 创建文件应用服务并注入仓储、存储、权限、审计与上传策略。 */
    public AssetFileApplicationService(
            ContentFileRepository files,
            AssetFileRepository assetFiles,
            OutboxEventRepository outbox,
            AssetRepository assets,
            FileStorage storage,
            WorkspaceAccessService access,
            AuditService audit,
            FileUploadPolicy policy,
            Clock clock) {
        this.files = files;
        this.assetFiles = assetFiles;
        this.outbox = outbox;
        this.assets = assets;
        this.storage = storage;
        this.access = access;
        this.audit = audit;
        this.policy = policy;
        this.clock = clock;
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
        if (ContentScope.restrictedWriter(context) != null && !assets.isOwnedBy(workspaceId, assetId, actorId)) {
            throw new ApplicationExceptions.NotFound(ErrorMessages.ASSET_NOT_FOUND);
        }
        if (asset.status() != AssetStatus.DRAFT) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.ASSET_FILES_IMMUTABLE);
        }
        if (command.declaredSizeBytes() > policy.maxFileSizeBytes()) {
            throw new ApplicationExceptions.BadRequest(ErrorMessages.fileTooLarge(policy.maxFileSizeBytes()));
        }

        Path temporaryFile = null;
        try {
            temporaryFile = Files.createTempFile("content-ai-ops-upload-", ".tmp");
            StagedFile staged = stage(content, temporaryFile);
            String sha256 = HexFormat.of().formatHex(staged.sha256());
            ContentFile file = resolveContentFile(context.workspaceId(), command, staged, sha256, temporaryFile);
            OffsetDateTime now = OffsetDateTime.now(clock);
            AssetFile attachment = assetFiles.createOrGet(
                    AssetFile.create(context.workspaceId(), assetId, file, context.actorId(), now));
            outbox.append(OutboxEvent.fileUploaded(context.workspaceId(), file.id(), now));
            audit.recordSuccess(
                    AuditContext.actor(context.workspaceId(), context.actorId(), request),
                    AuditAction.FILE_UPLOAD,
                    "FileObject",
                    file.id());
            return attachment;
        } catch (IOException exception) {
            throw new ApplicationExceptions.StorageFailure(ErrorMessages.FILE_STORAGE_FAILED, exception);
        } finally {
            deleteQuietly(temporaryFile);
        }
    }

    /** 将已暂存文件关联到草稿资产；供独立上传任务确认复用，保持相同权限、隔离与审计约束。 */
    @Transactional
    public AssetFile attachExistingFile(
            UUID workspaceId, UUID assetId, UUID fileId, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        Asset asset = requireAsset(context.workspaceId(), assetId);
        if (ContentScope.restrictedWriter(context) != null && !assets.isOwnedBy(workspaceId, assetId, actorId)) {
            throw new ApplicationExceptions.NotFound(ErrorMessages.ASSET_NOT_FOUND);
        }
        if (asset.status() != AssetStatus.DRAFT) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.ASSET_FILES_IMMUTABLE);
        }
        ContentFile file = files.findById(context.workspaceId(), fileId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.FILE_NOT_FOUND));
        if (file.securityStatus() == SecurityStatus.INFECTED) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.FILE_QUARANTINED);
        }
        if (file.securityStatus() == SecurityStatus.SCAN_FAILED) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.FILE_SCAN_FAILED_BLOCKED);
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        AssetFile attachment =
                assetFiles.createOrGet(AssetFile.create(context.workspaceId(), assetId, file, context.actorId(), now));
        outbox.append(OutboxEvent.fileUploaded(context.workspaceId(), file.id(), now));
        audit.recordSuccess(
                AuditContext.actor(context.workspaceId(), context.actorId(), request),
                AuditAction.FILE_UPLOAD,
                "FileObject",
                file.id());
        return attachment;
    }

    /** 分页查询指定资产已关联的文件。 */
    @Transactional(readOnly = true)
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
        if (ContentScope.restrictedActor(context) != null && !assets.isVisibleTo(workspaceId, assetId, actorId))
            throw new ApplicationExceptions.NotFound(ErrorMessages.ASSET_NOT_FOUND);
        if (assetFiles.isWorkOrderStagingAsset(workspaceId, assetId)
                && !context.membership().roles().contains(WorkspaceRole.OPERATOR)
                && !assets.isOwnedBy(workspaceId, assetId, actorId)) {
            throw new ApplicationExceptions.NotFound(ErrorMessages.ASSET_NOT_FOUND);
        }
        var fetched = ContentScope.restrictedActor(context) == null
                ? assetFiles.findByAsset(context.workspaceId(), assetId, page.offset(), page.fetchSize())
                : assetFiles.findVisibleByAsset(workspaceId, assetId, actorId, page.offset(), page.fetchSize());
        audit.recordReadSuccess(
                AuditContext.actor(context.workspaceId(), context.actorId(), request),
                AuditAction.FILE_LIST,
                "Asset",
                assetId);
        return PageResult.fromFetched(fetched, page);
    }

    /** 打开工作空间内文件内容并记录下载审计。 */
    @Transactional(readOnly = true)
    public DownloadedFile download(UUID workspaceId, UUID fileId, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FILE_READ, request);
        ContentFile file = files.findById(context.workspaceId(), fileId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.FILE_NOT_FOUND));
        if (file.securityStatus() == SecurityStatus.INFECTED) {
            throw new ApplicationExceptions.Forbidden(ErrorMessages.FILE_QUARANTINED);
        }
        if (file.securityStatus() == SecurityStatus.SCAN_FAILED) {
            throw new ApplicationExceptions.Forbidden(ErrorMessages.FILE_SCAN_FAILED_BLOCKED);
        }
        if (file.securityStatus() != SecurityStatus.CLEAN) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.FILE_SECURITY_PENDING);
        }
        if (!assetFiles.hasActiveAsset(context.workspaceId(), fileId)
                || (ContentScope.restrictedActor(context) != null
                        && !assetFiles.hasAccessibleAsset(workspaceId, fileId, actorId))) {
            audit.recordDenied(
                    AuditContext.actor(context.workspaceId(), context.actorId(), request),
                    AuditAction.FILE_DOWNLOAD,
                    "FileObject",
                    fileId);
            throw new ApplicationExceptions.Forbidden(ErrorMessages.FILE_ACCESS_UNAVAILABLE);
        }
        try {
            InputStream content = storage.open(file.objectKey());
            audit.recordReadSuccess(
                    AuditContext.actor(context.workspaceId(), context.actorId(), request),
                    AuditAction.FILE_DOWNLOAD,
                    "FileObject",
                    file.id());
            return new DownloadedFile(file, content);
        } catch (IOException exception) {
            throw new ApplicationExceptions.StorageFailure(ErrorMessages.FILE_CONTENT_UNAVAILABLE, exception);
        }
    }

    /** 将上传流复制到临时文件并同步计算摘要，超过上限时立即终止。 */
    private StagedFile stage(InputStream content, Path temporaryFile) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("当前 Java 运行时不支持 SHA-256", exception);
        }
        long totalBytes = 0;
        DigestInputStream input = new DigestInputStream(content, digest);
        try (OutputStream output = Files.newOutputStream(temporaryFile)) {
            byte[] buffer = new byte[COPY_BUFFER_SIZE];
            int read;
            while ((read = input.read(buffer)) != -1) {
                totalBytes += read;
                if (totalBytes > policy.maxFileSizeBytes()) {
                    throw new ApplicationExceptions.BadRequest(ErrorMessages.fileTooLarge(policy.maxFileSizeBytes()));
                }
                output.write(buffer, 0, read);
            }
        }
        if (totalBytes == 0) {
            throw new ApplicationExceptions.BadRequest(ErrorMessages.FILE_EMPTY);
        }
        return new StagedFile(totalBytes, digest.digest());
    }

    /** 先按摘要去重；未命中时写入唯一候选对象，再通过数据库唯一键裁决并发上传。 */
    private ContentFile resolveContentFile(
            UUID workspaceId, FileUploadCommand command, StagedFile staged, String sha256, Path temporaryFile)
            throws IOException {
        ContentFile existing = files.findBySha256(workspaceId, sha256).orElse(null);
        if (existing != null) {
            ensureStored(existing, temporaryFile);
            return existing;
        }

        UUID fileId = UUID.randomUUID();
        String objectKey = objectKey(workspaceId, fileId);
        ContentFile candidate = ContentFile.create(
                fileId,
                workspaceId,
                command.originalName(),
                staged.sizeBytes(),
                command.contentType(),
                sha256,
                objectKey,
                OffsetDateTime.now(clock));
        storage.put(objectKey, temporaryFile);
        registerRollbackCleanup(objectKey);
        ContentFile resolved = files.createOrGet(candidate);
        if (!resolved.id().equals(candidate.id())) {
            deleteObjectQuietly(objectKey);
            ensureStored(resolved, temporaryFile);
        }
        return resolved;
    }

    /** 只在工作空间租户内校验资产存在，不触发额外的资产读取审计。 */
    private Asset requireAsset(UUID workspaceId, UUID assetId) {
        return assets.findById(workspaceId, assetId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.ASSET_NOT_FOUND));
    }

    /** 若已有数据库记录但存储内容缺失，使用本次匹配摘要的内容进行自愈。 */
    private void ensureStored(ContentFile file, Path temporaryFile) throws IOException {
        if (!storage.exists(file.objectKey())) {
            storage.put(file.objectKey(), temporaryFile);
        }
    }

    /** 为每个候选文件生成不可预测且带租户前缀的对象键。 */
    private String objectKey(UUID workspaceId, UUID fileId) {
        return "workspaces/" + workspaceId + "/objects/" + fileId + ".bin";
    }

    /** 事务回滚时移除本次唯一写入的候选对象，避免留下孤立内容。 */
    private void registerRollbackCleanup(String objectKey) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            /** 仅在事务未成功提交时删除候选对象。 */
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) {
                    deleteObjectQuietly(objectKey);
                }
            }
        });
    }

    /** 删除对象失败不覆盖原始业务异常。 */
    private void deleteObjectQuietly(String objectKey) {
        try {
            storage.delete(objectKey);
        } catch (IOException ignored) {
            // 清理失败保留原始业务结果，孤立对象可由后续巡检处理。
        }
    }

    /** 删除本地临时文件失败不影响响应。 */
    private void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // 临时目录由运行时管理，忽略清理失败。
        }
    }

    private record StagedFile(long sizeBytes, byte[] sha256) {}
}
