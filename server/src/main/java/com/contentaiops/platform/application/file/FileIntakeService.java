package com.contentaiops.platform.application.file;

import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.port.out.file.*;
import com.contentaiops.platform.application.port.out.processing.OutboxEventRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.domain.file.ContentFile;
import com.contentaiops.platform.domain.processing.OutboxEvent;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.function.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.*;

/** 资产附件、制作稿、独立队列与重试共用的有界暂存、预检和存储入口。 */
@Service
public class FileIntakeService {
    private static final int BUFFER_SIZE = 8192;
    private final ContentFileRepository files;
    private final FileStorage storage;
    private final WorkspaceRepository workspaces;
    private final WorkspaceUploadPolicyService policies;
    private final UploadPrechecker prechecker;
    private final OutboxEventRepository outbox;
    private final Clock clock;
    /** 注入存储、配额、探测与任务发件箱。 */
    public FileIntakeService(
            ContentFileRepository files,
            FileStorage storage,
            WorkspaceRepository workspaces,
            WorkspaceUploadPolicyService policies,
            UploadPrechecker prechecker,
            OutboxEventRepository outbox,
            Clock clock) {
        this.files = files;
        this.storage = storage;
        this.workspaces = workspaces;
        this.policies = policies;
        this.prechecker = prechecker;
        this.outbox = outbox;
        this.clock = clock;
    }
    /** 暂存文件及其可信元数据；调用方必须关闭以移除临时文件。 */
    public record Staged(
            Path path,
            String originalName,
            String declaredMime,
            String extension,
            long sizeBytes,
            String sha256,
            String mimeType,
            String detectedMimeType,
            String failureCode,
            String failureReason,
            boolean quarantined)
            implements AutoCloseable {
        /** 返回预检是否可进入存储阶段。 */
        public boolean passed() {
            return failureCode == null;
        }
        /** 清理临时文件，不覆盖原业务异常。 */
        @Override
        public void close() {
            if (path != null)
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                }
        }
    }
    /** 存储结果保留底层重复身份，业务关联仍由用户确认。 */
    public record Stored(ContentFile file, UUID duplicateFileId) {}

    /** 在数据库事务外暂存和探测，阶段回调可独立落库；取消检查不会依赖前端按钮状态。 */
    public Staged inspect(
            UUID workspaceId, FileUploadCommand command, Consumer<String> phase, BooleanSupplier cancelled) {
        var limits = policies.effective(workspaceId);
        String name = ContentFile.normalizeOriginalName(command.originalName());
        String mime = command.contentType() == null || command.contentType().isBlank()
                ? ""
                : ContentFile.normalizeMimeType(command.contentType());
        String ext = extension(name);
        if (!limits.allowedExtensions().contains(ext) || !prechecker.supports(ext))
            return failure(
                    null,
                    name,
                    mime,
                    ext,
                    0,
                    null,
                    "",
                    "UNSUPPORTED_EXTENSION",
                    "不支持的文件扩展名：" + ext + "（允许：" + String.join("、", new TreeSet<>(limits.allowedExtensions())),
                    false);
        if (command.declaredSizeBytes() > limits.maxFileSizeBytes())
            return failure(
                    null,
                    name,
                    mime,
                    ext,
                    0,
                    null,
                    "",
                    "FILE_TOO_LARGE",
                    com.contentaiops.platform.application.error.ErrorMessages.fileTooLarge(limits.maxFileSizeBytes()),
                    false);
        Path path = null;
        try {
            path = Files.createTempFile("content-ai-ops-intake-", ".tmp");
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long size = 0;
            long nextCancellationCheck = 0;
            int read;
            byte[] buffer = new byte[BUFFER_SIZE];
            try (OutputStream output = Files.newOutputStream(path)) {
                while ((read = command.content().read(buffer)) != -1) {
                    if (size >= nextCancellationCheck && cancelled.getAsBoolean())
                        return failure(path, name, mime, ext, size, null, "", "UPLOAD_CANCELLED", "上传已经取消", false);
                    if (size >= nextCancellationCheck) nextCancellationCheck = size + 1024L * 1024L;
                    size += read;
                    if (size > limits.maxFileSizeBytes())
                        return failure(
                                path,
                                name,
                                mime,
                                ext,
                                size,
                                null,
                                "",
                                "FILE_TOO_LARGE",
                                com.contentaiops.platform.application.error.ErrorMessages.fileTooLarge(
                                        limits.maxFileSizeBytes()),
                                false);
                    output.write(buffer, 0, read);
                    digest.update(buffer, 0, read);
                }
            }
            if (size == 0)
                return failure(
                        path,
                        name,
                        mime,
                        ext,
                        0,
                        null,
                        "",
                        "EMPTY_FILE",
                        com.contentaiops.platform.application.error.ErrorMessages.FILE_EMPTY,
                        false);
            phase.accept("UPLOADED");
            phase.accept("CHECKING");
            var checked = prechecker.check(ext, mime, path);
            String sha = HexFormat.of().formatHex(digest.digest());
            if (checked.outcome() != UploadPrechecker.Outcome.PASSED)
                return failure(
                        path,
                        name,
                        mime,
                        ext,
                        size,
                        sha,
                        checked.detectedMimeType(),
                        checked.failureCode(),
                        checked.failureReason(),
                        checked.outcome() == UploadPrechecker.Outcome.QUARANTINED);
            return new Staged(
                    path,
                    name,
                    mime,
                    ext,
                    size,
                    sha,
                    checked.canonicalMimeType(),
                    checked.detectedMimeType(),
                    null,
                    null,
                    false);
        } catch (IOException error) {
            if (path != null)
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                }
            throw new ApplicationExceptions.StorageFailure("上传读取或暂存失败", error);
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("当前运行时不支持 SHA-256", error);
        } catch (RuntimeException error) {
            if (path != null)
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                }
            throw error;
        }
    }
    /** 存储前在空间锁内重新读取策略，复用去重对象不重复计入配额，回读核对摘要。 */
    @Transactional(noRollbackFor = {ApplicationExceptions.BadRequest.class, ApplicationExceptions.Conflict.class})
    public Stored store(UUID workspaceId, Staged staged) {
        return store(workspaceId, staged, new RequestMetadata(null, null));
    }
    /** 实际上传入口显式传递请求信息，禁止依赖 Worker 线程中的 HTTP 上下文。 */
    @Transactional(noRollbackFor = {ApplicationExceptions.BadRequest.class, ApplicationExceptions.Conflict.class})
    public Stored store(UUID workspaceId, Staged staged, RequestMetadata request) {
        if (!staged.passed()) throw new ApplicationExceptions.BadRequest(staged.failureReason());
        workspaces.lockQualification(workspaceId);
        var limits = policies.effective(workspaceId);
        if (!limits.allowedExtensions().contains(staged.extension()) || staged.sizeBytes() > limits.maxFileSizeBytes())
            throw new ApplicationExceptions.Conflict("上传期间空间限制已变更，请按最新限制重新上传");
        ContentFile latest = files.findBySha256(workspaceId, staged.sha256()).orElse(null);
        if (latest != null
                && latest.lifecycleStatus() == com.contentaiops.platform.domain.file.FileLifecycleStatus.ARCHIVED)
            throw new ApplicationExceptions.Conflict("同摘要文件已归档，请先在文件保留页面恢复，不能通过重传绕过归档");
        ContentFile existing = latest != null
                        && latest.lifecycleStatus() != com.contentaiops.platform.domain.file.FileLifecycleStatus.DELETED
                ? latest
                : null;
        int revision = latest == null ? 1 : latest.storageRevision() + (existing == null ? 1 : 0);
        if (existing == null && staged.sizeBytes() > limits.workspaceQuotaBytes() - files.sumStoredBytes(workspaceId))
            throw new ApplicationExceptions.BadRequest("工作空间存储配额不足，配额 " + limits.workspaceQuotaBytes() + " 字节");
        try {
            if (existing != null) {
                ensureStored(existing, staged.path());
                verifyStored(existing);
                outbox.append(OutboxEvent.fileUploaded(workspaceId, existing.id(), OffsetDateTime.now(clock))
                        .withTrace(request.requestId(), request.traceId()));
                return new Stored(existing, existing.id());
            }
            UUID id = UUID.randomUUID();
            String key = "workspaces/" + workspaceId + "/objects/" + id + ".bin";
            ContentFile candidate = ContentFile.create(
                    id,
                    workspaceId,
                    staged.originalName(),
                    staged.sizeBytes(),
                    staged.mimeType(),
                    staged.sha256(),
                    key,
                    OffsetDateTime.now(clock),
                    revision);
            // 注册在写入之前，即使写入部分失败也由事务回滚清理唯一候选对象。
            cleanupOnRollback(key);
            storage.put(key, staged.path());
            try {
                verifyStored(candidate);
            } catch (RuntimeException failure) {
                delete(key);
                throw failure;
            }
            ContentFile resolved = files.createOrGet(candidate);
            if (!resolved.id().equals(id)) {
                delete(key);
                ensureStored(resolved, staged.path());
                verifyStored(resolved);
            }
            outbox.append(OutboxEvent.fileUploaded(workspaceId, resolved.id(), OffsetDateTime.now(clock))
                    .withTrace(request.requestId(), request.traceId()));
            return new Stored(resolved, resolved.id().equals(id) ? null : resolved.id());
        } catch (IOException error) {
            throw new ApplicationExceptions.StorageFailure("文件存储写入失败", error);
        }
    }
    /** 构造可持久化的逐文件失败结果。 */
    private Staged failure(
            Path path,
            String name,
            String mime,
            String ext,
            long size,
            String sha,
            String detected,
            String code,
            String reason,
            boolean quarantine) {
        return new Staged(path, name, mime, ext, size, sha, "", detected, code, reason, quarantine);
    }
    /** 提取规范化扩展名。 */
    public static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
    /** 补写已有同摘要对象的缺失存储，不改变其稳定身份。 */
    private void ensureStored(ContentFile file, Path path) throws IOException {
        if (!storage.exists(file.objectKey())) storage.put(file.objectKey(), path);
    }
    /** 回读对象校验服务端摘要，避免损坏对象被复用。 */
    public void verifyStored(ContentFile file) throws IOException {
        try (InputStream input = storage.open(file.objectKey())) {
            verifyBytes(file, input);
        }
    }

    /** 清理副本与正式对象使用相同的长度和摘要判定，流由调用方关闭。 */
    static void verifyBytes(ContentFile file, InputStream input) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[BUFFER_SIZE];
            int read;
            long actualSize = 0;
            while ((read = input.read(buf)) != -1) {
                actualSize += read;
                digest.update(buf, 0, read);
            }
            if (actualSize != file.sizeBytes()
                    || !HexFormat.of().formatHex(digest.digest()).equals(file.sha256()))
                throw new ApplicationExceptions.BadRequest("存储对象摘要核对失败，请重新上传");
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }
    /** 唯一候选对象随事务回滚清理，绝不删除已复用对象。 */
    private void cleanupOnRollback(String key) {
        if (TransactionSynchronizationManager.isSynchronizationActive())
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED) delete(key);
                }
            });
    }
    /** 对象清理失败保留原异常，交由后续巡检。 */
    private void delete(String key) {
        try {
            storage.delete(key);
        } catch (IOException ignored) {
        }
    }
}
