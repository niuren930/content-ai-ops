package com.contentaiops.platform.domain.upload;

import com.contentaiops.platform.domain.file.ContentFile;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 上传任务聚合根。
 *
 * <p>上传与预检同步执行，任务只落库待确认或终态结果；确认与取消通过领域方法推进状态。
 */
public final class UploadJob {
    private static final Pattern SHA256_PATTERN = Pattern.compile("^[0-9a-f]{64}$");

    private final UUID id;
    private final UUID workspaceId;
    private final UUID batchId;
    private UploadJobStatus status;
    private final String originalName;
    private final long sizeBytes;
    private final String declaredMimeType;
    private final String detectedMimeType;
    private final String mimeType;
    private final String sha256;
    private final UUID fileObjectId;
    private final UUID duplicateFileId;
    private final String failureCode;
    private final String failureReason;
    private ConfirmAction confirmAction;
    private UUID resultAssetId;
    private UUID resultVersionId;
    private final UUID createdBy;
    private final OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;
    private final long lockVersion;
    private final UUID retryOfJobId;

    /** 仅通过工厂或持久化重建入口创建任务，确保字段经过统一校验。 */
    private UploadJob(
            UUID id,
            UUID workspaceId,
            UUID batchId,
            UploadJobStatus status,
            String originalName,
            long sizeBytes,
            String declaredMimeType,
            String detectedMimeType,
            String mimeType,
            String sha256,
            UUID fileObjectId,
            UUID duplicateFileId,
            String failureCode,
            String failureReason,
            ConfirmAction confirmAction,
            UUID resultAssetId,
            UUID resultVersionId,
            UUID createdBy,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt,
            long lockVersion,
            UUID retryOfJobId) {
        this.id = Objects.requireNonNull(id, "id");
        this.workspaceId = Objects.requireNonNull(workspaceId, "workspaceId");
        this.batchId = Objects.requireNonNull(batchId, "batchId");
        this.status = Objects.requireNonNull(status, "status");
        this.originalName = ContentFile.normalizeOriginalName(originalName);
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("上传文件大小不能为负数");
        }
        this.sizeBytes = sizeBytes;
        this.declaredMimeType = declaredMimeType == null ? "" : declaredMimeType;
        this.detectedMimeType = detectedMimeType == null ? "" : detectedMimeType;
        this.mimeType = mimeType == null ? "" : mimeType;
        this.sha256 = sha256;
        if (sha256 != null && !SHA256_PATTERN.matcher(sha256).matches()) {
            throw new IllegalArgumentException("上传任务摘要必须为 64 位小写十六进制");
        }
        this.fileObjectId = fileObjectId;
        this.duplicateFileId = duplicateFileId;
        this.failureCode = failureCode == null ? "" : failureCode;
        this.failureReason = failureReason == null ? "" : failureReason;
        this.confirmAction = confirmAction;
        this.resultAssetId = resultAssetId;
        this.resultVersionId = resultVersionId;
        this.createdBy = Objects.requireNonNull(createdBy, "createdBy");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
        this.lockVersion = lockVersion;
        if (retryOfJobId != null && retryOfJobId.equals(id)) {
            throw new IllegalArgumentException("重试任务不能指向自身");
        }
        this.retryOfJobId = retryOfJobId;
    }

    /** 创建可在网络传输前持久化的队列项，实际字节与摘要在服务端完成暂存后填写。 */
    public static UploadJob queued(
            UUID workspaceId, UUID batchId, String name, String mime, UUID actorId, OffsetDateTime now, UUID retryOf) {
        return new UploadJob(
                UUID.randomUUID(),
                workspaceId,
                batchId,
                retryOf == null ? UploadJobStatus.QUEUED : UploadJobStatus.RETRYING,
                name,
                0,
                mime,
                "",
                "",
                null,
                null,
                null,
                "",
                "",
                null,
                null,
                null,
                actorId,
                now,
                now,
                0,
                retryOf);
    }
    /** 仅允许正常阶段按顺序推进，取消或终态不允许迟到请求复活。 */
    public void advance(UploadJobStatus next, OffsetDateTime now) {
        boolean allowed = (next == UploadJobStatus.UPLOADING
                        && (status == UploadJobStatus.QUEUED || status == UploadJobStatus.RETRYING))
                || (next == UploadJobStatus.UPLOADED && status == UploadJobStatus.UPLOADING)
                || (next == UploadJobStatus.CHECKING && status == UploadJobStatus.UPLOADED);
        if (!allowed) throw new UploadJobStateException("上传阶段已变化，请刷新队列");
        status = next;
        updatedAt = now;
    }
    /** 将预检结果写回原任务身份，锁版本来自当前加载值；禁止取消后迟到入库。 */
    public UploadJob completeWith(UploadJob outcome, OffsetDateTime now) {
        if (status != UploadJobStatus.CHECKING
                && status != UploadJobStatus.UPLOADING
                && status != UploadJobStatus.UPLOADED
                && !(outcome.status == UploadJobStatus.FAILED
                        && (status == UploadJobStatus.QUEUED || status == UploadJobStatus.RETRYING)))
            throw new UploadJobStateException("上传任务已结束，不能写回文件");
        return new UploadJob(
                id,
                workspaceId,
                batchId,
                outcome.status,
                originalName,
                outcome.sizeBytes,
                declaredMimeType,
                outcome.detectedMimeType,
                outcome.mimeType,
                outcome.sha256,
                outcome.fileObjectId,
                outcome.duplicateFileId,
                outcome.failureCode,
                outcome.failureReason,
                null,
                null,
                null,
                createdBy,
                createdAt,
                now,
                lockVersion,
                retryOfJobId);
    }

    /** 幂等队列使用调用方规范化后的稳定任务身份。 */
    public UploadJob withIdentity(UUID jobId) {
        return new UploadJob(
                jobId,
                workspaceId,
                batchId,
                status,
                originalName,
                sizeBytes,
                declaredMimeType,
                detectedMimeType,
                mimeType,
                sha256,
                fileObjectId,
                duplicateFileId,
                failureCode,
                failureReason,
                confirmAction,
                resultAssetId,
                resultVersionId,
                createdBy,
                createdAt,
                updatedAt,
                lockVersion,
                retryOfJobId);
    }
    /** 创建预检通过、等待用户确认的上传任务。 */
    public static UploadJob ready(
            UUID workspaceId,
            UUID batchId,
            String originalName,
            String declaredMimeType,
            UUID createdBy,
            OffsetDateTime now,
            UUID fileObjectId,
            long sizeBytes,
            String detectedMimeType,
            String mimeType,
            String sha256,
            UUID duplicateFileId) {
        Objects.requireNonNull(fileObjectId, "fileObjectId");
        if (sizeBytes <= 0) {
            throw new IllegalArgumentException("预检通过的文件大小必须大于 0");
        }
        return new UploadJob(
                UUID.randomUUID(),
                workspaceId,
                batchId,
                UploadJobStatus.READY_FOR_CONFIRM,
                originalName,
                sizeBytes,
                declaredMimeType,
                detectedMimeType,
                mimeType,
                ContentFile.requireSha256(sha256),
                fileObjectId,
                duplicateFileId,
                "",
                "",
                null,
                null,
                null,
                createdBy,
                now,
                now,
                0L,
                null);
    }

    /** 创建预检失败的上传任务，记录失败代码与面向用户的原因。 */
    public static UploadJob failed(
            UUID workspaceId,
            UUID batchId,
            String originalName,
            String declaredMimeType,
            UUID createdBy,
            OffsetDateTime now,
            String detectedMimeType,
            String failureCode,
            String failureReason) {
        return rejected(
                UploadJobStatus.FAILED,
                workspaceId,
                batchId,
                originalName,
                declaredMimeType,
                createdBy,
                now,
                detectedMimeType,
                failureCode,
                failureReason);
    }

    /** 创建风险隔离的上传任务；隔离任务不可确认登记，只能取消或重新上传。 */
    public static UploadJob quarantined(
            UUID workspaceId,
            UUID batchId,
            String originalName,
            String declaredMimeType,
            UUID createdBy,
            OffsetDateTime now,
            String detectedMimeType,
            String failureCode,
            String failureReason) {
        return rejected(
                UploadJobStatus.QUARANTINED,
                workspaceId,
                batchId,
                originalName,
                declaredMimeType,
                createdBy,
                now,
                detectedMimeType,
                failureCode,
                failureReason);
    }

    /** 构造未通过预检的任务，统一校验失败原因代码不能为空。 */
    private static UploadJob rejected(
            UploadJobStatus status,
            UUID workspaceId,
            UUID batchId,
            String originalName,
            String declaredMimeType,
            UUID createdBy,
            OffsetDateTime now,
            String detectedMimeType,
            String failureCode,
            String failureReason) {
        if (failureCode == null || failureCode.isBlank()) {
            throw new IllegalArgumentException("失败原因代码不能为空");
        }
        return new UploadJob(
                UUID.randomUUID(),
                workspaceId,
                batchId,
                status,
                originalName,
                0,
                declaredMimeType,
                detectedMimeType,
                "",
                null,
                null,
                null,
                failureCode,
                failureReason,
                null,
                null,
                null,
                createdBy,
                now,
                now,
                0L,
                null);
    }

    /** 从持久化数据重建上传任务。 */
    public static UploadJob reconstitute(
            UUID id,
            UUID workspaceId,
            UUID batchId,
            UploadJobStatus status,
            String originalName,
            long sizeBytes,
            String declaredMimeType,
            String detectedMimeType,
            String mimeType,
            String sha256,
            UUID fileObjectId,
            UUID duplicateFileId,
            String failureCode,
            String failureReason,
            ConfirmAction confirmAction,
            UUID resultAssetId,
            UUID resultVersionId,
            UUID createdBy,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt,
            long lockVersion) {
        return reconstitute(
                id,
                workspaceId,
                batchId,
                status,
                originalName,
                sizeBytes,
                declaredMimeType,
                detectedMimeType,
                mimeType,
                sha256,
                fileObjectId,
                duplicateFileId,
                failureCode,
                failureReason,
                confirmAction,
                resultAssetId,
                resultVersionId,
                createdBy,
                createdAt,
                updatedAt,
                lockVersion,
                null);
    }

    /** 从持久化数据重建上传任务，并保留单项重试来源任务标识。 */
    public static UploadJob reconstitute(
            UUID id,
            UUID workspaceId,
            UUID batchId,
            UploadJobStatus status,
            String originalName,
            long sizeBytes,
            String declaredMimeType,
            String detectedMimeType,
            String mimeType,
            String sha256,
            UUID fileObjectId,
            UUID duplicateFileId,
            String failureCode,
            String failureReason,
            ConfirmAction confirmAction,
            UUID resultAssetId,
            UUID resultVersionId,
            UUID createdBy,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt,
            long lockVersion,
            UUID retryOfJobId) {
        return new UploadJob(
                id,
                workspaceId,
                batchId,
                status,
                originalName,
                sizeBytes,
                declaredMimeType,
                detectedMimeType,
                mimeType,
                sha256,
                fileObjectId,
                duplicateFileId,
                failureCode,
                failureReason,
                confirmAction,
                resultAssetId,
                resultVersionId,
                createdBy,
                createdAt,
                updatedAt,
                lockVersion,
                retryOfJobId);
    }

    /** 返回指向原失败或隔离任务的副本，供单项重试落库前记录来源关系；不修改原对象。 */
    public UploadJob withRetryOf(UUID originalJobId) {
        Objects.requireNonNull(originalJobId, "originalJobId");
        return new UploadJob(
                id,
                workspaceId,
                batchId,
                status,
                originalName,
                sizeBytes,
                declaredMimeType,
                detectedMimeType,
                mimeType,
                sha256,
                fileObjectId,
                duplicateFileId,
                failureCode,
                failureReason,
                confirmAction,
                resultAssetId,
                resultVersionId,
                createdBy,
                createdAt,
                updatedAt,
                lockVersion,
                originalJobId);
    }

    /** 按用户选择确认任务；跳过进入取消，其余动作进入已登记并记录结果对象。 */
    public void confirm(ConfirmAction action, UUID assetId, UUID versionId, OffsetDateTime now) {
        if (status != UploadJobStatus.READY_FOR_CONFIRM) {
            throw new UploadJobStateException("上传任务当前状态不可确认登记");
        }
        Objects.requireNonNull(action, "action");
        boolean skip = action == ConfirmAction.SKIP;
        if (skip && (assetId != null || versionId != null)) {
            throw new IllegalArgumentException("跳过动作不能携带资产或版本结果");
        }
        if (action == ConfirmAction.CREATE_ASSET || action == ConfirmAction.LINK_EXISTING) {
            if (assetId == null || versionId != null) {
                throw new IllegalArgumentException("新建资产或关联资产必须仅记录资产结果");
            }
        }
        if (action == ConfirmAction.APPEND_VERSION && (assetId == null || versionId == null)) {
            throw new IllegalArgumentException("追加版本必须同时记录资产和版本结果");
        }
        this.confirmAction = action;
        this.resultAssetId = assetId;
        this.resultVersionId = versionId;
        this.status = skip ? UploadJobStatus.CANCELLED : UploadJobStatus.IMPORTED;
        this.updatedAt = Objects.requireNonNull(now, "now");
    }

    /** 取消尚未确认的上传任务；已取消时保持幂等。 */
    public void cancel(OffsetDateTime now) {
        if (status == UploadJobStatus.CANCELLED) {
            return;
        }
        if (status == UploadJobStatus.IMPORTED) {
            throw new UploadJobStateException("已确认登记的上传任务不能取消");
        }
        this.status = UploadJobStatus.CANCELLED;
        this.updatedAt = Objects.requireNonNull(now, "now");
    }

    /** 返回任务 ID。 */
    public UUID id() {
        return id;
    }

    /** 返回所属工作空间 ID。 */
    public UUID workspaceId() {
        return workspaceId;
    }

    /** 返回所属上传批次 ID。 */
    public UUID batchId() {
        return batchId;
    }

    /** 返回任务状态。 */
    public UploadJobStatus status() {
        return status;
    }

    /** 返回规范化后的原始文件名。 */
    public String originalName() {
        return originalName;
    }

    /** 返回实际暂存的字节数。 */
    public long sizeBytes() {
        return sizeBytes;
    }

    /** 返回客户端声明的 MIME 类型。 */
    public String declaredMimeType() {
        return declaredMimeType;
    }

    /** 返回服务端探测到的 MIME 类型。 */
    public String detectedMimeType() {
        return detectedMimeType;
    }

    /** 返回写入文件对象的规范 MIME 类型。 */
    public String mimeType() {
        return mimeType;
    }

    /** 返回文件 SHA-256 摘要。 */
    public String sha256() {
        return sha256;
    }

    /** 返回关联的文件对象 ID。 */
    public UUID fileObjectId() {
        return fileObjectId;
    }

    /** 返回重复候选文件对象 ID。 */
    public UUID duplicateFileId() {
        return duplicateFileId;
    }

    /** 返回失败或隔离原因代码。 */
    public String failureCode() {
        return failureCode;
    }

    /** 返回失败或隔离原因说明。 */
    public String failureReason() {
        return failureReason;
    }

    /** 返回确认动作。 */
    public ConfirmAction confirmAction() {
        return confirmAction;
    }

    /** 返回确认后的资产 ID。 */
    public UUID resultAssetId() {
        return resultAssetId;
    }

    /** 返回确认后的版本 ID。 */
    public UUID resultVersionId() {
        return resultVersionId;
    }

    /** 返回上传人用户 ID。 */
    public UUID createdBy() {
        return createdBy;
    }

    /** 返回创建时间。 */
    public OffsetDateTime createdAt() {
        return createdAt;
    }

    /** 返回最近更新时间。 */
    public OffsetDateTime updatedAt() {
        return updatedAt;
    }

    /** 返回乐观锁版本号。 */
    public long lockVersion() {
        return lockVersion;
    }

    /** 返回单项重试来源任务 ID；首次上传的任务为空。 */
    public UUID retryOfJobId() {
        return retryOfJobId;
    }
}
