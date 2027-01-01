package com.contentaiops.platform.application.upload;

import com.contentaiops.platform.application.asset.AssetApplicationService;
import com.contentaiops.platform.application.asset.AssetVersionApplicationService;
import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.command.CommandIdempotencyService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.file.AssetFileApplicationService;
import com.contentaiops.platform.application.file.FileUploadCommand;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.pagination.PageResult;
import com.contentaiops.platform.application.port.out.file.ContentFileRepository;
import com.contentaiops.platform.application.port.out.upload.UploadJobFilter;
import com.contentaiops.platform.application.port.out.upload.UploadJobRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workspace.ContentScope;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.application.workspace.WorkspaceContext;
import com.contentaiops.platform.domain.asset.Asset;
import com.contentaiops.platform.domain.asset.AssetVersion;
import com.contentaiops.platform.domain.asset.VersionContent;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.command.CommandOperation;
import com.contentaiops.platform.domain.file.ContentFile;
import com.contentaiops.platform.domain.file.SecurityStatus;
import com.contentaiops.platform.domain.upload.ConfirmAction;
import com.contentaiops.platform.domain.upload.DuplicateAsset;
import com.contentaiops.platform.domain.upload.UploadBatch;
import com.contentaiops.platform.domain.upload.UploadJob;
import com.contentaiops.platform.domain.upload.UploadJobStatus;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 编排独立上传任务用例：上传暂存、服务端预检、重复候选提示、幂等确认登记与取消。
 *
 * <p>上传与预检同步执行，上传成功只代表文件进入暂存存储，不直接创建资产或版本；确认动作才写入资产关联或草稿版本。
 */
@Service
public class UploadApplicationService {

    private final UploadJobRepository uploadJobs;
    private final ContentFileRepository files;
    private final WorkspaceRepository workspaces;
    private final WorkspaceAccessService access;
    private final AuditService audit;
    private final AssetApplicationService assetService;
    private final AssetVersionApplicationService versionService;
    private final AssetFileApplicationService fileService;
    private final Clock clock;
    /** 已接入创建命令的持久化幂等回执。 */
    private final CommandIdempotencyService commands;

    private final com.contentaiops.platform.application.file.FileIntakeService intake;

    /** 注入上传任务所需仓储、存储、权限、审计、上传策略和资产用例依赖。 */
    public UploadApplicationService(
            UploadJobRepository uploadJobs,
            ContentFileRepository files,
            WorkspaceRepository workspaces,
            WorkspaceAccessService access,
            AuditService audit,
            AssetApplicationService assetService,
            AssetVersionApplicationService versionService,
            AssetFileApplicationService fileService,
            Clock clock,
            com.contentaiops.platform.application.file.FileIntakeService intake,
            CommandIdempotencyService commands) {
        this.uploadJobs = uploadJobs;
        this.files = files;
        this.workspaces = workspaces;
        this.access = access;
        this.audit = audit;
        this.assetService = assetService;
        this.versionService = versionService;
        this.fileService = fileService;
        this.clock = clock;
        this.commands = commands;
        this.intake = intake;
    }

    /** 创建新的空上传批次，用于将多个文件归入同一队列分组。 */
    @Transactional
    public UploadBatch createBatch(UUID workspaceId, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        UploadBatch batch = UploadBatch.create(context.workspaceId(), actorId, OffsetDateTime.now(clock));
        return uploadJobs.createBatch(batch);
    }

    /** 按空间、主体和 UUID 重试同一个批次创建；角色收回后不能借旧回执取回结果。 */
    @Transactional
    public UploadBatch createBatch(UUID workspaceId, UUID requestKey, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        workspaces.lockQualification(workspaceId);
        var context = access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        UUID id = commands.execute(
                workspaceId,
                actorId,
                CommandOperation.UPLOAD_BATCH_CREATE,
                requestKey,
                java.util.Map.of(),
                request,
                () -> createBatch(workspaceId, actorId, request).id());
        var batch = uploadJobs
                .findBatch(workspaceId, id)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.UPLOAD_BATCH_NOT_FOUND));
        if (ContentScope.restrictedFileWriter(context) != null
                && !batch.createdBy().equals(actorId))
            throw new ApplicationExceptions.NotFound(ErrorMessages.UPLOAD_BATCH_NOT_FOUND);
        return batch;
    }

    /** 上传单个文件并执行服务端预检；预检失败或隔离也返回已落库任务及原因。 */
    @Transactional
    public UploadJobDetail upload(
            UUID workspaceId, UUID batchId, FileUploadCommand command, UUID actorId, RequestMetadata request) {
        try (InputStream content = command.content()) {
            return uploadWithContent(workspaceId, batchId, command, content, actorId, request);
        } catch (IOException exception) {
            throw new ApplicationExceptions.StorageFailure(ErrorMessages.FILE_STORAGE_FAILED, exception);
        }
    }

    /** 在调用方已取得上传流所有权的前提下执行批次归属、暂存、预检与任务落库。 */
    private UploadJobDetail uploadWithContent(
            UUID workspaceId,
            UUID batchId,
            FileUploadCommand command,
            InputStream content,
            UUID actorId,
            RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        workspaces.lockQualification(workspaceId);
        OffsetDateTime now = OffsetDateTime.now(clock);
        UploadBatch batch = resolveBatch(context, batchId, actorId, now);
        UploadJob job = precheckAndStore(context, batch, command, content, actorId, now, request);
        uploadJobs.create(job);
        audit.recordSuccess(
                AuditContext.actor(context.workspaceId(), context.actorId(), request),
                AuditAction.UPLOAD_JOB_CREATE,
                "UploadJob",
                job.id());
        return detail(context, job);
    }

    /** 所有兼容入口均复用统一预检与存储，业务确认仍由上传任务控制。 */
    private UploadJob precheckAndStore(
            WorkspaceContext context,
            UploadBatch batch,
            FileUploadCommand command,
            InputStream content,
            UUID actorId,
            OffsetDateTime now,
            RequestMetadata request) {
        try (var staged = intake.inspect(context.workspaceId(), command, phase -> {}, () -> false)) {
            if (!staged.passed())
                return staged.quarantined()
                        ? UploadJob.quarantined(
                                context.workspaceId(),
                                batch.id(),
                                staged.originalName(),
                                staged.declaredMime(),
                                actorId,
                                now,
                                staged.detectedMimeType(),
                                staged.failureCode(),
                                staged.failureReason())
                        : UploadJob.failed(
                                context.workspaceId(),
                                batch.id(),
                                staged.originalName(),
                                staged.declaredMime(),
                                actorId,
                                now,
                                staged.detectedMimeType(),
                                staged.failureCode(),
                                staged.failureReason());
            try {
                var stored = intake.store(context.workspaceId(), staged, request);
                return UploadJob.ready(
                        context.workspaceId(),
                        batch.id(),
                        staged.originalName(),
                        staged.declaredMime(),
                        actorId,
                        now,
                        stored.file().id(),
                        staged.sizeBytes(),
                        staged.detectedMimeType(),
                        staged.mimeType(),
                        staged.sha256(),
                        stored.duplicateFileId());
            } catch (ApplicationExceptions.BadRequest failure) {
                return UploadJob.failed(
                        context.workspaceId(),
                        batch.id(),
                        staged.originalName(),
                        staged.declaredMime(),
                        actorId,
                        now,
                        staged.detectedMimeType(),
                        failure.getMessage().contains("配额") ? "WORKSPACE_QUOTA_EXCEEDED" : "STORAGE_VERIFY_FAILED",
                        failure.getMessage());
            }
        }
    }

    /** 用户确认上传任务：按动作创建资产、关联资产、追加版本或跳过；重复提交返回首次结果。 */
    @Transactional
    public UploadJobDetail confirm(
            UUID workspaceId,
            UUID jobId,
            ConfirmAction action,
            UUID assetId,
            String title,
            UUID previousVersionId,
            VersionContent content,
            UUID actorId,
            RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        workspaces.lockQualification(workspaceId);
        UploadJob job = requireVisibleJob(context, jobId, true);
        if (action == null) {
            throw new ApplicationExceptions.BadRequest("确认动作不能为空");
        }
        // 已确认或已取消任务重复提交同一动作时直接返回首次结果，动作不一致返回冲突。
        if (job.confirmAction() != null
                && (job.status() == UploadJobStatus.IMPORTED || job.status() == UploadJobStatus.CANCELLED)) {
            if (job.confirmAction() == action) {
                return detail(context, job);
            }
            throw new ApplicationExceptions.Conflict(ErrorMessages.UPLOAD_CONFIRM_CONFLICT);
        }
        if (uploadJobs.batchClosed(workspaceId, job.batchId()))
            throw new ApplicationExceptions.Conflict("批次已经取消，不能继续确认登记");
        // 只有预检通过且仍待确认的任务可以写入资产关联或版本。
        if (job.status() != UploadJobStatus.READY_FOR_CONFIRM) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.UPLOAD_NOT_CONFIRMABLE);
        }
        ContentFile file = files.findById(context.workspaceId(), job.fileObjectId())
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.FILE_NOT_FOUND));
        // 异步安全扫描可能在上传后更新状态，确认前再次拦截风险或扫描失败文件。
        if (file.lifecycleStatus() != com.contentaiops.platform.domain.file.FileLifecycleStatus.ACTIVE)
            throw new ApplicationExceptions.Conflict("文件已归档或物理清理，请先恢复可用文件");
        if (file.securityStatus() == SecurityStatus.INFECTED || file.securityStatus() == SecurityStatus.SCAN_FAILED) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.UPLOAD_FILE_BLOCKED);
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        // 按用户动作执行写入并在同一事务内收敛任务状态，失败时整体回滚。
        switch (action) {
            case SKIP -> job.confirm(ConfirmAction.SKIP, null, null, now);
            case CREATE_ASSET -> {
                if (title == null || title.isBlank()) {
                    throw new ApplicationExceptions.BadRequest(ErrorMessages.UPLOAD_TITLE_REQUIRED);
                }
                Asset asset = assetService.create(context.workspaceId(), title, actorId, request);
                fileService.attachExistingFile(context.workspaceId(), asset.id(), file.id(), actorId, request);
                job.confirm(ConfirmAction.CREATE_ASSET, asset.id(), null, now);
            }
            case LINK_EXISTING -> {
                if (assetId == null) {
                    throw new ApplicationExceptions.BadRequest(ErrorMessages.UPLOAD_LINK_ASSET_REQUIRED);
                }
                fileService.attachExistingFile(context.workspaceId(), assetId, file.id(), actorId, request);
                job.confirm(ConfirmAction.LINK_EXISTING, assetId, null, now);
            }
            case APPEND_VERSION -> {
                if (assetId == null) {
                    throw new ApplicationExceptions.BadRequest(ErrorMessages.UPLOAD_LINK_ASSET_REQUIRED);
                }
                if (content == null) {
                    throw new ApplicationExceptions.BadRequest(ErrorMessages.UPLOAD_VERSION_CONTENT_REQUIRED);
                }
                if (!content.fileIds().equals(List.of(file.id()))) {
                    throw new ApplicationExceptions.BadRequest(ErrorMessages.UPLOAD_VERSION_FILES_MISMATCH);
                }
                fileService.attachExistingFile(context.workspaceId(), assetId, file.id(), actorId, request);
                // 使用由任务 ID 派生的确定性幂等键，重复确认不会产生第二个版本。
                UUID requestKey = UUID.nameUUIDFromBytes(("upload-job:" + job.id()).getBytes(StandardCharsets.UTF_8));
                AssetVersion version = versionService.create(
                        context.workspaceId(), assetId, requestKey, previousVersionId, content, actorId, request);
                job.confirm(ConfirmAction.APPEND_VERSION, assetId, version.id(), now);
            }
        }
        // 任务状态与对象写入同事务提交，并记录确认动作审计。
        uploadJobs.update(job);
        audit.recordSuccess(
                AuditContext.actor(context.workspaceId(), context.actorId(), request),
                AuditAction.UPLOAD_JOB_CONFIRM,
                "UploadJob",
                job.id());
        return detail(context, job);
    }

    /** 取消未确认的上传任务；已取消任务保持幂等，已登记任务拒绝取消。 */
    @Transactional
    public UploadJobDetail cancel(UUID workspaceId, UUID jobId, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        workspaces.lockQualification(workspaceId);
        UploadJob job = requireVisibleJob(context, jobId, true);
        job.cancel(OffsetDateTime.now(clock));
        uploadJobs.update(job);
        audit.recordSuccess(
                AuditContext.actor(context.workspaceId(), context.actorId(), request),
                AuditAction.UPLOAD_JOB_CANCEL,
                "UploadJob",
                job.id());
        return detail(context, job);
    }

    /** 分页查询当前用户可见的上传批次，按创建时间倒序。 */
    @Transactional(readOnly = true)
    public PageResult<UploadBatch> listBatches(
            UUID workspaceId, PageRequest page, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        UUID createdBy = ContentScope.restrictedReader(context, WorkspacePermission.FILE_WRITE);
        return PageResult.fromFetched(
                uploadJobs.listBatches(context.workspaceId(), createdBy, page.offset(), page.fetchSize()), page);
    }

    /** 查询上传批次详情与当前可见任务的状态汇总数量。 */
    @Transactional(readOnly = true)
    public UploadBatchDetail batchDetail(UUID workspaceId, UUID batchId, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        UploadBatch batch = requireVisibleBatch(context, batchId);
        UUID createdByFilter = ContentScope.restrictedReader(context, WorkspacePermission.FILE_WRITE);
        List<UploadJob> jobs = uploadJobs.listByBatch(context.workspaceId(), batchId, createdByFilter);
        return UploadBatchDetail.from(batch, jobs);
    }

    /** 取消批次内未入库任务；已入库任务保持原状且不删除已登记资产，重复调用保持幂等。 */
    @Transactional
    public UploadBatchCancelResult cancelBatch(UUID workspaceId, UUID batchId, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        UploadBatch batch = requireVisibleBatch(context, batchId);
        if (ContentScope.restrictedFileWriter(context) != null
                && !batch.createdBy().equals(actorId))
            throw new ApplicationExceptions.NotFound(ErrorMessages.UPLOAD_BATCH_NOT_FOUND);
        UUID createdByFilter = ContentScope.restrictedFileWriter(context);
        uploadJobs.lockBatch(workspaceId, batchId);
        uploadJobs.closeBatch(workspaceId, batchId);
        // 按固定顺序逐个锁定批次任务，与单项确认、取消和重试串行化，避免重复取消或状态覆盖。
        List<UUID> jobIds = uploadJobs.listByBatch(context.workspaceId(), batchId, createdByFilter).stream()
                .map(UploadJob::id)
                .sorted(Comparator.comparing(UUID::toString))
                .toList();
        OffsetDateTime now = OffsetDateTime.now(clock);
        int cancelled = 0;
        int importedKept = 0;
        int alreadyCancelled = 0;
        for (UUID jobId : jobIds) {
            UploadJob job = uploadJobs.lockById(context.workspaceId(), jobId).orElse(null);
            if (job == null) {
                continue;
            }
            if (job.status() == UploadJobStatus.IMPORTED) {
                importedKept++;
                continue;
            }
            if (job.status() == UploadJobStatus.CANCELLED) {
                alreadyCancelled++;
                continue;
            }
            // 进行中、待确认、失败和隔离任务均收敛为已取消，避免批次清理后仍残留可写入口。
            job.cancel(now);
            uploadJobs.update(job);
            cancelled++;
        }
        audit.recordSuccess(
                AuditContext.actor(context.workspaceId(), context.actorId(), request),
                AuditAction.UPLOAD_BATCH_CANCEL,
                "UploadBatch",
                batch.id());
        return new UploadBatchCancelResult(batch.id(), jobIds.size(), cancelled, importedKept, alreadyCancelled);
    }

    /** 分页查询当前用户可见的上传任务，支持上传人、状态、批次、类型、失败原因和时间范围组合筛选。 */
    @Transactional(readOnly = true)
    public PageResult<UploadJobDetail> list(
            UUID workspaceId, UploadJobFilter filter, PageRequest page, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        UploadJobFilter requested =
                filter == null ? new UploadJobFilter(null, null, null, null, null, null, null) : filter;
        UUID restrictedActor = ContentScope.restrictedReader(context, WorkspacePermission.FILE_WRITE);
        UUID createdBy;
        if (restrictedActor != null) {
            // 受派范围成员只能查看本人上传任务；指定其他上传人时返回空页，避免泄露存在性。
            if (requested.createdBy() != null && !requested.createdBy().equals(actorId)) {
                return PageResult.fromFetched(List.of(), page);
            }
            createdBy = actorId;
        } else {
            createdBy = requested.createdBy();
        }
        if (requested.createdFrom() != null
                && requested.createdTo() != null
                && requested.createdFrom().isAfter(requested.createdTo())) {
            throw new ApplicationExceptions.BadRequest(ErrorMessages.UPLOAD_LIST_TIME_RANGE_INVALID);
        }
        UploadJobFilter normalized = new UploadJobFilter(
                createdBy,
                requested.status(),
                requested.batchId(),
                normalizeExtension(requested.extension()),
                normalizeFailureCode(requested.failureCode()),
                requested.createdFrom(),
                requested.createdTo());
        List<UploadJobDetail> fetched =
                uploadJobs.list(context.workspaceId(), normalized, page.offset(), page.fetchSize()).stream()
                        .map(job -> detail(context, job))
                        .toList();
        return PageResult.fromFetched(fetched, page);
    }

    /** 规范化扩展名筛选：去掉前导点、转小写并限制为字母数字，避免通配符进入模糊匹配。 */
    private String normalizeExtension(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim().toLowerCase(Locale.ROOT);
        if (value.startsWith(".")) {
            value = value.substring(1);
        }
        if (!value.matches("[a-z0-9]{1,16}")) {
            throw new ApplicationExceptions.BadRequest(ErrorMessages.UPLOAD_LIST_EXTENSION_INVALID);
        }
        return value;
    }

    /** 规范化失败原因代码筛选：去空白、转大写并限制长度，与预检器失败代码保持一致。 */
    private String normalizeFailureCode(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim().toUpperCase(Locale.ROOT);
        if (value.length() > 64) {
            throw new ApplicationExceptions.BadRequest(ErrorMessages.UPLOAD_LIST_FAILURE_CODE_TOO_LONG);
        }
        return value;
    }

    /** 查询批次并校验当前用户可见范围；受派范围成员只能访问本人创建的批次。 */
    private UploadBatch requireVisibleBatch(WorkspaceContext context, UUID batchId) {
        UploadBatch batch = uploadJobs
                .findBatch(context.workspaceId(), batchId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.UPLOAD_BATCH_NOT_FOUND));
        if (ContentScope.restrictedReader(context, WorkspacePermission.FILE_WRITE) != null
                && !batch.createdBy().equals(context.actorId())) {
            throw new ApplicationExceptions.NotFound(ErrorMessages.UPLOAD_BATCH_NOT_FOUND);
        }
        return batch;
    }

    /** 单项重试失败或隔离任务：使用替换文件自身文件名在同一批次重新预检，原任务保持不变以保留失败历史。 */
    @Transactional
    public UploadJobDetail retry(
            UUID workspaceId, UUID jobId, FileUploadCommand command, UUID actorId, RequestMetadata request) {
        if (command == null || command.content() == null) {
            access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
            throw new ApplicationExceptions.BadRequest(ErrorMessages.UPLOAD_RETRY_FILE_REQUIRED);
        }
        try (InputStream content = command.content()) {
            return retryWithContent(workspaceId, jobId, command, content, actorId, request);
        } catch (IOException exception) {
            throw new ApplicationExceptions.StorageFailure(ErrorMessages.FILE_STORAGE_FAILED, exception);
        }
    }

    /** 在调用方持有重试上传流所有权期间锁定原任务、校验状态并生成带来源关联的新任务。 */
    private UploadJobDetail retryWithContent(
            UUID workspaceId,
            UUID jobId,
            FileUploadCommand command,
            InputStream content,
            UUID actorId,
            RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        workspaces.lockQualification(workspaceId);
        UploadJob original = requireVisibleJob(context, jobId, true);
        if (original.status() != UploadJobStatus.FAILED && original.status() != UploadJobStatus.QUARANTINED) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.UPLOAD_JOB_NOT_RETRYABLE);
        }
        if (uploadJobs.hasActiveRetry(context.workspaceId(), original.id())) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.UPLOAD_JOB_RETRY_ACTIVE);
        }
        UploadBatch batch = uploadJobs
                .findBatch(context.workspaceId(), original.batchId())
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.UPLOAD_BATCH_NOT_FOUND));
        if (ContentScope.restrictedFileWriter(context) != null
                && !batch.createdBy().equals(actorId)) {
            throw new ApplicationExceptions.NotFound(ErrorMessages.UPLOAD_BATCH_NOT_FOUND);
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        if (uploadJobs.batchClosed(workspaceId, batch.id())) throw new ApplicationExceptions.Conflict("已取消的批次不能重试");
        // 使用替换文件自身文件名重新执行完整预检，允许纠正扩展名或内容；来源关系通过 retryOfJobId 保留。
        UploadJob produced = precheckAndStore(context, batch, command, content, actorId, now, request);
        UploadJob retried = produced.withRetryOf(original.id());
        uploadJobs.create(retried);
        audit.recordSuccess(
                AuditContext.actor(context.workspaceId(), context.actorId(), request),
                AuditAction.UPLOAD_JOB_RETRY,
                "UploadJob",
                retried.id());
        return detail(context, retried);
    }

    /** 查询单个上传任务详情；受派范围用户只能查看本人上传的任务。 */
    @Transactional(readOnly = true)
    public UploadJobDetail get(UUID workspaceId, UUID jobId, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        return detail(context, requireVisibleJob(context, jobId, false));
    }

    /** 构造预检失败任务，集中传递工作空间与批次上下文。 */
    private UploadJob failed(
            WorkspaceContext context,
            UploadBatch batch,
            String originalName,
            String declaredMime,
            UUID actorId,
            OffsetDateTime now,
            String detectedMimeType,
            String failureCode,
            String failureReason) {
        return UploadJob.failed(
                context.workspaceId(),
                batch.id(),
                originalName,
                declaredMime,
                actorId,
                now,
                detectedMimeType,
                failureCode,
                failureReason);
    }

    /** 取得批次：未指定时创建新批次，指定时校验归属；受派范围用户不能向他人批次追加。 */
    private UploadBatch resolveBatch(WorkspaceContext context, UUID batchId, UUID actorId, OffsetDateTime now) {
        if (batchId == null) {
            return uploadJobs.createBatch(UploadBatch.create(context.workspaceId(), actorId, now));
        }
        UploadBatch batch = uploadJobs
                .findBatch(context.workspaceId(), batchId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.UPLOAD_BATCH_NOT_FOUND));
        if (ContentScope.restrictedFileWriter(context) != null
                && !batch.createdBy().equals(actorId)) {
            throw new ApplicationExceptions.NotFound(ErrorMessages.UPLOAD_BATCH_NOT_FOUND);
        }
        uploadJobs.lockBatch(context.workspaceId(), batch.id());
        if (uploadJobs.batchClosed(context.workspaceId(), batch.id()))
            throw new ApplicationExceptions.Conflict("已取消的批次不能继续上传");
        return batch;
    }

    /** 查询任务并校验当前用户可见范围；加锁版本用于确认和取消的串行化。 */
    private UploadJob requireVisibleJob(WorkspaceContext context, UUID jobId, boolean lock) {
        if (lock) {
            var snapshot = uploadJobs
                    .findById(context.workspaceId(), jobId)
                    .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.UPLOAD_JOB_NOT_FOUND));
            uploadJobs.lockBatch(context.workspaceId(), snapshot.batchId());
        }
        UploadJob job = (lock
                        ? uploadJobs.lockById(context.workspaceId(), jobId)
                        : uploadJobs.findById(context.workspaceId(), jobId))
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.UPLOAD_JOB_NOT_FOUND));
        if ((lock
                                ? ContentScope.restrictedFileWriter(context)
                                : ContentScope.restrictedReader(context, WorkspacePermission.FILE_WRITE))
                        != null
                && !job.createdBy().equals(context.actorId())) {
            throw new ApplicationExceptions.NotFound(ErrorMessages.UPLOAD_JOB_NOT_FOUND);
        }
        return job;
    }

    /** 组装任务详情：补充关联文件安全状态和重复候选资产摘要。 */
    private UploadJobDetail detail(WorkspaceContext context, UploadJob job) {
        String securityStatus = null;
        if (job.fileObjectId() != null) {
            securityStatus = files.findById(job.workspaceId(), job.fileObjectId())
                    .map(file -> file.securityStatus().name())
                    .orElse(null);
        }
        // 上传权限不包含资产读取权，未获授权时不返回关联标题和标识。
        List<DuplicateAsset> duplicates =
                job.duplicateFileId() == null || !context.membership().allows(WorkspacePermission.ASSET_READ)
                        ? List.of()
                        : uploadJobs.findLinkedAssets(
                                job.workspaceId(), job.duplicateFileId(), ContentScope.restrictedActor(context));
        Long received =
                job.status() == UploadJobStatus.UPLOADING && job.createdBy().equals(context.actorId())
                        ? uploadJobs.receivedPartBytes(context.workspaceId(), job.id())
                        : null;
        return new UploadJobDetail(
                job,
                securityStatus,
                duplicates,
                received,
                received == null ? null : uploadJobs.declaredSize(context.workspaceId(), job.id()));
    }
}
