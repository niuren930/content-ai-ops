package com.contentaiops.platform.application.upload;

import com.contentaiops.platform.application.asset.AssetApplicationService;
import com.contentaiops.platform.application.asset.AssetVersionApplicationService;
import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.file.AssetFileApplicationService;
import com.contentaiops.platform.application.file.FileUploadCommand;
import com.contentaiops.platform.application.file.FileUploadPolicy;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.pagination.PageResult;
import com.contentaiops.platform.application.port.out.file.ContentFileRepository;
import com.contentaiops.platform.application.port.out.file.FileStorage;
import com.contentaiops.platform.application.port.out.processing.OutboxEventRepository;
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
import com.contentaiops.platform.domain.file.ContentFile;
import com.contentaiops.platform.domain.file.SecurityStatus;
import com.contentaiops.platform.domain.processing.OutboxEvent;
import com.contentaiops.platform.domain.upload.ConfirmAction;
import com.contentaiops.platform.domain.upload.DuplicateAsset;
import com.contentaiops.platform.domain.upload.UploadBatch;
import com.contentaiops.platform.domain.upload.UploadJob;
import com.contentaiops.platform.domain.upload.UploadJobStatus;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 编排独立上传任务用例：上传暂存、服务端预检、重复候选提示、幂等确认登记与取消。
 *
 * <p>上传与预检同步执行，上传成功只代表文件进入暂存存储，不直接创建资产或版本；确认动作才写入资产关联或草稿版本。
 */
@Service
public class UploadApplicationService {
    private static final int COPY_BUFFER_SIZE = 8192;

    private final UploadJobRepository uploadJobs;
    private final ContentFileRepository files;
    private final OutboxEventRepository outbox;
    private final WorkspaceRepository workspaces;
    private final FileStorage storage;
    private final WorkspaceAccessService access;
    private final AuditService audit;
    private final FileUploadPolicy policy;
    private final UploadPolicy uploadPolicy;
    private final UploadPrechecker prechecker;
    private final AssetApplicationService assetService;
    private final AssetVersionApplicationService versionService;
    private final AssetFileApplicationService fileService;
    private final Clock clock;

    /** 注入上传任务所需仓储、存储、权限、审计、上传策略和资产用例依赖。 */
    public UploadApplicationService(
            UploadJobRepository uploadJobs,
            ContentFileRepository files,
            OutboxEventRepository outbox,
            WorkspaceRepository workspaces,
            FileStorage storage,
            WorkspaceAccessService access,
            AuditService audit,
            FileUploadPolicy policy,
            UploadPolicy uploadPolicy,
            UploadPrechecker prechecker,
            AssetApplicationService assetService,
            AssetVersionApplicationService versionService,
            AssetFileApplicationService fileService,
            Clock clock) {
        this.uploadJobs = uploadJobs;
        this.files = files;
        this.outbox = outbox;
        this.workspaces = workspaces;
        this.storage = storage;
        this.access = access;
        this.audit = audit;
        this.policy = policy;
        this.uploadPolicy = uploadPolicy;
        this.prechecker = prechecker;
        this.assetService = assetService;
        this.versionService = versionService;
        this.fileService = fileService;
        this.clock = clock;
    }

    /** 创建新的空上传批次，用于将多个文件归入同一队列分组。 */
    @Transactional
    public UploadBatch createBatch(UUID workspaceId, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        UploadBatch batch = UploadBatch.create(context.workspaceId(), actorId, OffsetDateTime.now(clock));
        return uploadJobs.createBatch(batch);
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
        OffsetDateTime now = OffsetDateTime.now(clock);
        UploadBatch batch = resolveBatch(context, batchId, actorId, now);
        UploadJob job = precheckAndStore(context, batch, command, content, actorId, now);
        uploadJobs.create(job);
        audit.recordSuccess(
                AuditContext.actor(context.workspaceId(), context.actorId(), request),
                AuditAction.UPLOAD_JOB_CREATE,
                "UploadJob",
                job.id());
        return detail(job);
    }

    /** 执行扩展名、大小、空文件、内容预检、配额、去重与存储摘要核对，并返回待确认或失败任务。 */
    private UploadJob precheckAndStore(
            WorkspaceContext context,
            UploadBatch batch,
            FileUploadCommand command,
            InputStream content,
            UUID actorId,
            OffsetDateTime now) {
        String originalName = ContentFile.normalizeOriginalName(command.originalName());
        String declaredMime = normalizeDeclaredMime(command.contentType());
        String extension = extensionOf(originalName);
        // 扩展名必须同时在策略白名单和内置预检支持范围内，否则不进入暂存阶段。
        if (extension.isEmpty() || !uploadPolicy.allowsExtension(extension) || !prechecker.supports(extension)) {
            return failed(
                    context,
                    batch,
                    originalName,
                    declaredMime,
                    actorId,
                    now,
                    "",
                    "UNSUPPORTED_EXTENSION",
                    "不支持的文件扩展名："
                            + (extension.isEmpty() ? "无扩展名" : extension)
                            + "（允许："
                            + effectiveAllowedExtensionText()
                            + "）");
        }
        // 先按声明大小快速拒绝，真实字节数仍会在流式暂存时按上限再次检查。
        if (command.declaredSizeBytes() > policy.maxFileSizeBytes()) {
            return failed(
                    context,
                    batch,
                    originalName,
                    declaredMime,
                    actorId,
                    now,
                    "",
                    "FILE_TOO_LARGE",
                    ErrorMessages.fileTooLarge(policy.maxFileSizeBytes()));
        }
        Path temporaryFile = null;
        try {
            // 暂存到运行时临时文件并同步计算大小与 SHA-256，避免大文件常驻内存。
            temporaryFile = Files.createTempFile("content-ai-ops-upload-job-", ".tmp");
            StageOutcome stageOutcome = stage(content, temporaryFile);
            if (stageOutcome.failureCode() != null) {
                return failed(
                        context,
                        batch,
                        originalName,
                        declaredMime,
                        actorId,
                        now,
                        "",
                        stageOutcome.failureCode(),
                        stageOutcome.failureReason());
            }
            StagedFile staged = stageOutcome.staged();
            // 内容探测区分隔离与确定性失败：隔离保留风险原因并拒绝后续确认登记。
            UploadPrechecker.Result result = prechecker.check(extension, declaredMime, temporaryFile);
            if (result.outcome() == UploadPrechecker.Outcome.QUARANTINED) {
                return UploadJob.quarantined(
                        context.workspaceId(),
                        batch.id(),
                        originalName,
                        declaredMime,
                        actorId,
                        now,
                        result.detectedMimeType(),
                        result.failureCode(),
                        result.failureReason());
            }
            if (result.outcome() == UploadPrechecker.Outcome.FAILED) {
                return failed(
                        context,
                        batch,
                        originalName,
                        declaredMime,
                        actorId,
                        now,
                        result.detectedMimeType(),
                        result.failureCode(),
                        result.failureReason());
            }
            // 配额检查与同摘要复用登记需要串行化，避免并发上传同时通过配额校验。
            workspaces.lockQualification(context.workspaceId());
            ContentFile existing =
                    files.findBySha256(context.workspaceId(), staged.sha256()).orElse(null);
            // 已有同摘要文件对象时复用存储，不重复计入工作空间配额。
            if (existing == null) {
                long usage = files.sumStoredBytes(context.workspaceId());
                if (usage + staged.sizeBytes() > uploadPolicy.workspaceQuotaBytes()) {
                    return failed(
                            context,
                            batch,
                            originalName,
                            declaredMime,
                            actorId,
                            now,
                            result.detectedMimeType(),
                            "WORKSPACE_QUOTA_EXCEEDED",
                            "工作空间存储配额不足：配额 "
                                    + formatBytes(uploadPolicy.workspaceQuotaBytes())
                                    + "，已使用 "
                                    + formatBytes(usage)
                                    + "，本次 "
                                    + formatBytes(staged.sizeBytes()));
                }
            }
            StoredOutcome stored =
                    storeAndVerify(context.workspaceId(), originalName, staged, result, existing, temporaryFile, now);
            if (stored.failureCode() != null) {
                return failed(
                        context,
                        batch,
                        originalName,
                        declaredMime,
                        actorId,
                        now,
                        result.detectedMimeType(),
                        stored.failureCode(),
                        stored.failureReason());
            }
            ContentFile file = stored.file();
            // 登记文件上传事件供异步扫描消费，并返回等待用户确认登记的任务。
            outbox.append(OutboxEvent.fileUploaded(context.workspaceId(), file.id(), now));
            return UploadJob.ready(
                    context.workspaceId(),
                    batch.id(),
                    originalName,
                    declaredMime,
                    actorId,
                    now,
                    file.id(),
                    staged.sizeBytes(),
                    result.detectedMimeType(),
                    result.canonicalMimeType(),
                    staged.sha256(),
                    stored.duplicateFileId());
        } catch (IOException exception) {
            throw new ApplicationExceptions.StorageFailure(ErrorMessages.FILE_STORAGE_FAILED, exception);
        } finally {
            deleteQuietly(temporaryFile);
        }
    }

    /** 将上传流写入临时文件并同步计算摘要；超限或空文件返回失败原因而非抛出异常。 */
    private StageOutcome stage(InputStream content, Path temporaryFile) {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("当前 Java 运行时不支持 SHA-256", exception);
        }
        long totalBytes = 0;
        try (OutputStream output = Files.newOutputStream(temporaryFile)) {
            byte[] buffer = new byte[COPY_BUFFER_SIZE];
            int read;
            // 边写临时文件边累计大小与摘要；超过上限立即中止并返回失败原因。
            while ((read = content.read(buffer)) != -1) {
                totalBytes += read;
                if (totalBytes > policy.maxFileSizeBytes()) {
                    return StageOutcome.failed("FILE_TOO_LARGE", ErrorMessages.fileTooLarge(policy.maxFileSizeBytes()));
                }
                output.write(buffer, 0, read);
                digest.update(buffer, 0, read);
            }
        } catch (IOException exception) {
            throw new ApplicationExceptions.StorageFailure(ErrorMessages.FILE_READ_FAILED, exception);
        }
        if (totalBytes == 0) {
            return StageOutcome.failed("EMPTY_FILE", ErrorMessages.FILE_EMPTY);
        }
        return StageOutcome.staged(new StagedFile(totalBytes, HexFormat.of().formatHex(digest.digest())));
    }

    /** 写入或复用文件对象并核对存储摘要；失败时返回失败原因。 */
    private StoredOutcome storeAndVerify(
            UUID workspaceId,
            String originalName,
            StagedFile staged,
            UploadPrechecker.Result precheck,
            ContentFile existing,
            Path temporaryFile,
            OffsetDateTime now)
            throws IOException {
        // 复用已有文件对象前核对存储摘要；对象缺失时用本次同摘要内容补写并再次校验。
        if (existing != null) {
            ensureStored(existing, temporaryFile);
            if (!matchesStored(existing.objectKey(), staged.sha256())) {
                return StoredOutcome.failed("STORAGE_VERIFY_FAILED", "文件写入存储后摘要核对失败，请重新上传");
            }
            return StoredOutcome.stored(existing, existing.id());
        }
        // 新文件先写入带租户前缀的对象键并回读核对摘要，再登记文件对象；
        // 若并发上传已登记同摘要对象，则清理本次候选对象后改用已有对象。
        UUID fileId = UUID.randomUUID();
        String objectKey = objectKey(workspaceId, fileId);
        ContentFile candidate = ContentFile.create(
                fileId,
                workspaceId,
                originalName,
                staged.sizeBytes(),
                precheck.canonicalMimeType(),
                staged.sha256(),
                objectKey,
                now);
        storage.put(objectKey, temporaryFile);
        registerRollbackCleanup(objectKey);
        if (!matchesStored(objectKey, staged.sha256())) {
            deleteObjectQuietly(objectKey);
            return StoredOutcome.failed("STORAGE_VERIFY_FAILED", "文件写入存储后摘要核对失败，请重新上传");
        }
        ContentFile resolved = files.createOrGet(candidate);
        if (!resolved.id().equals(fileId)) {
            deleteObjectQuietly(objectKey);
            ensureStored(resolved, temporaryFile);
            if (!matchesStored(resolved.objectKey(), staged.sha256())) {
                return StoredOutcome.failed("STORAGE_VERIFY_FAILED", "文件写入存储后摘要核对失败，请重新上传");
            }
            return StoredOutcome.stored(resolved, resolved.id());
        }
        return StoredOutcome.stored(resolved, null);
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
        UploadJob job = requireVisibleJob(context, jobId, true);
        if (action == null) {
            throw new ApplicationExceptions.BadRequest("确认动作不能为空");
        }
        // 已确认或已取消任务重复提交同一动作时直接返回首次结果，动作不一致返回冲突。
        if (job.confirmAction() != null
                && (job.status() == UploadJobStatus.IMPORTED || job.status() == UploadJobStatus.CANCELLED)) {
            if (job.confirmAction() == action) {
                return detail(job);
            }
            throw new ApplicationExceptions.Conflict(ErrorMessages.UPLOAD_CONFIRM_CONFLICT);
        }
        // 只有预检通过且仍待确认的任务可以写入资产关联或版本。
        if (job.status() != UploadJobStatus.READY_FOR_CONFIRM) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.UPLOAD_NOT_CONFIRMABLE);
        }
        ContentFile file = files.findById(context.workspaceId(), job.fileObjectId())
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.FILE_NOT_FOUND));
        // 异步安全扫描可能在上传后更新状态，确认前再次拦截风险或扫描失败文件。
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
        return detail(job);
    }

    /** 取消未确认的上传任务；已取消任务保持幂等，已登记任务拒绝取消。 */
    @Transactional
    public UploadJobDetail cancel(UUID workspaceId, UUID jobId, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        UploadJob job = requireVisibleJob(context, jobId, true);
        job.cancel(OffsetDateTime.now(clock));
        uploadJobs.update(job);
        audit.recordSuccess(
                AuditContext.actor(context.workspaceId(), context.actorId(), request),
                AuditAction.UPLOAD_JOB_CANCEL,
                "UploadJob",
                job.id());
        return detail(job);
    }

    /** 分页查询当前用户可见的上传批次，按创建时间倒序。 */
    @Transactional(readOnly = true)
    public PageResult<UploadBatch> listBatches(
            UUID workspaceId, PageRequest page, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        UUID createdBy = ContentScope.restrictedActor(context);
        return PageResult.fromFetched(
                uploadJobs.listBatches(context.workspaceId(), createdBy, page.offset(), page.fetchSize()), page);
    }

    /** 查询上传批次详情与当前可见任务的状态汇总数量。 */
    @Transactional(readOnly = true)
    public UploadBatchDetail batchDetail(UUID workspaceId, UUID batchId, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        UploadBatch batch = requireVisibleBatch(context, batchId);
        UUID createdByFilter = ContentScope.restrictedActor(context);
        List<UploadJob> jobs = uploadJobs.listByBatch(context.workspaceId(), batchId, createdByFilter);
        return UploadBatchDetail.from(batch, jobs);
    }

    /** 取消批次内未入库任务；已入库任务保持原状且不删除已登记资产，重复调用保持幂等。 */
    @Transactional
    public UploadBatchCancelResult cancelBatch(UUID workspaceId, UUID batchId, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        UploadBatch batch = requireVisibleBatch(context, batchId);
        UUID createdByFilter = ContentScope.restrictedActor(context);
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
            // 待确认、失败和隔离任务均收敛为已取消，避免批次清理后仍残留可写入口。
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
        UUID restrictedActor = ContentScope.restrictedActor(context);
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
                        .map(this::detail)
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
        if (ContentScope.restrictedActor(context) != null && !batch.createdBy().equals(context.actorId())) {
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
        if (ContentScope.restrictedActor(context) != null && !batch.createdBy().equals(actorId)) {
            throw new ApplicationExceptions.NotFound(ErrorMessages.UPLOAD_BATCH_NOT_FOUND);
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        // 使用替换文件自身文件名重新执行完整预检，允许纠正扩展名或内容；来源关系通过 retryOfJobId 保留。
        UploadJob produced = precheckAndStore(context, batch, command, content, actorId, now);
        UploadJob retried = produced.withRetryOf(original.id());
        uploadJobs.create(retried);
        audit.recordSuccess(
                AuditContext.actor(context.workspaceId(), context.actorId(), request),
                AuditAction.UPLOAD_JOB_RETRY,
                "UploadJob",
                retried.id());
        return detail(retried);
    }

    /** 查询单个上传任务详情；受派范围用户只能查看本人上传的任务。 */
    @Transactional(readOnly = true)
    public UploadJobDetail get(UUID workspaceId, UUID jobId, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        return detail(requireVisibleJob(context, jobId, false));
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
        if (ContentScope.restrictedActor(context) != null && !batch.createdBy().equals(actorId)) {
            throw new ApplicationExceptions.NotFound(ErrorMessages.UPLOAD_BATCH_NOT_FOUND);
        }
        return batch;
    }

    /** 查询任务并校验当前用户可见范围；加锁版本用于确认和取消的串行化。 */
    private UploadJob requireVisibleJob(WorkspaceContext context, UUID jobId, boolean lock) {
        UploadJob job = (lock
                        ? uploadJobs.lockById(context.workspaceId(), jobId)
                        : uploadJobs.findById(context.workspaceId(), jobId))
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.UPLOAD_JOB_NOT_FOUND));
        if (ContentScope.restrictedActor(context) != null && !job.createdBy().equals(context.actorId())) {
            throw new ApplicationExceptions.NotFound(ErrorMessages.UPLOAD_JOB_NOT_FOUND);
        }
        return job;
    }

    /** 组装任务详情：补充关联文件安全状态和重复候选资产摘要。 */
    private UploadJobDetail detail(UploadJob job) {
        String securityStatus = null;
        if (job.fileObjectId() != null) {
            securityStatus = files.findById(job.workspaceId(), job.fileObjectId())
                    .map(file -> file.securityStatus().name())
                    .orElse(null);
        }
        List<DuplicateAsset> duplicates = job.duplicateFileId() == null
                ? List.of()
                : uploadJobs.findLinkedAssets(job.workspaceId(), job.duplicateFileId());
        return new UploadJobDetail(job, securityStatus, duplicates);
    }

    /** 规范化客户端声明 MIME，空白时返回空字符串。 */
    private String normalizeDeclaredMime(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            return "";
        }
        return ContentFile.normalizeMimeType(contentType);
    }

    /** 提取规范化文件名后的扩展名，不含点号并转为小写。 */
    private String extensionOf(String originalName) {
        int dot = originalName.lastIndexOf('.');
        if (dot < 0 || dot == originalName.length() - 1) {
            return "";
        }
        return originalName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /** 返回策略白名单与预检器实际支持扩展名的交集文案。 */
    private String effectiveAllowedExtensionText() {
        return uploadPolicy.allowedExtensions().stream()
                .filter(prechecker::supports)
                .sorted()
                .collect(Collectors.joining("、"));
    }

    /** 若已有文件对象但存储内容缺失，使用本次同摘要内容补写。 */
    private void ensureStored(ContentFile file, Path temporaryFile) throws IOException {
        if (!storage.exists(file.objectKey())) {
            storage.put(file.objectKey(), temporaryFile);
        }
    }

    /** 读取存储对象重新计算摘要并与预期比对，保障写入后可读且内容一致。 */
    private boolean matchesStored(String objectKey, String expectedSha256) {
        try (InputStream stored = storage.open(objectKey)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[COPY_BUFFER_SIZE];
            int read;
            while ((read = stored.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
            return HexFormat.of().formatHex(digest.digest()).equals(expectedSha256);
        } catch (IOException | NoSuchAlgorithmException exception) {
            return false;
        }
    }

    /** 为候选文件生成不可预测且带租户前缀的对象键。 */
    private String objectKey(UUID workspaceId, UUID fileId) {
        return "workspaces/" + workspaceId + "/objects/" + fileId + ".bin";
    }

    /** 事务回滚时移除本次唯一写入的候选对象。 */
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

    /** 将字节数格式化为便于阅读的容量提示。 */
    private String formatBytes(long bytes) {
        long kibibyte = 1024L;
        long mebibyte = kibibyte * 1024L;
        long gibibyte = mebibyte * 1024L;
        if (bytes >= gibibyte && bytes % gibibyte == 0) {
            return (bytes / gibibyte) + " GB";
        }
        if (bytes >= mebibyte && bytes % mebibyte == 0) {
            return (bytes / mebibyte) + " MB";
        }
        return bytes + " 字节";
    }

    private record StagedFile(long sizeBytes, String sha256) {}

    private record StageOutcome(StagedFile staged, String failureCode, String failureReason) {
        /** 构造暂存成功结果。 */
        static StageOutcome staged(StagedFile staged) {
            return new StageOutcome(staged, null, null);
        }

        /** 构造暂存失败结果。 */
        static StageOutcome failed(String failureCode, String failureReason) {
            return new StageOutcome(null, failureCode, failureReason);
        }
    }

    private record StoredOutcome(ContentFile file, UUID duplicateFileId, String failureCode, String failureReason) {
        /** 构造存储与摘要核对成功结果。 */
        static StoredOutcome stored(ContentFile file, UUID duplicateFileId) {
            return new StoredOutcome(file, duplicateFileId, null, null);
        }

        /** 构造存储摘要核对失败结果。 */
        static StoredOutcome failed(String failureCode, String failureReason) {
            return new StoredOutcome(null, null, failureCode, failureReason);
        }
    }
}
