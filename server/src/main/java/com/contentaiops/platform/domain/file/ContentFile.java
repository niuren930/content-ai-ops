package com.contentaiops.platform.domain.file;

import com.contentaiops.platform.domain.DomainMessages;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 内容文件聚合根。
 *
 * <p>文件对象只记录不可变的内容元数据；原始文件名会去除路径与控制字符，MIME 类型会规范化为安全的基类型。
 */
public final class ContentFile {
    private static final String DEFAULT_MIME_TYPE = "application/octet-stream";
    private static final String DEFAULT_FILE_NAME = "unnamed-file";
    private static final int MAX_FILE_NAME_LENGTH = 512;
    private static final int MAX_MIME_TYPE_LENGTH = 255;
    private static final Pattern SHA256_PATTERN = Pattern.compile("^[0-9a-f]{64}$");
    private static final Pattern MIME_TYPE_PATTERN =
            Pattern.compile("^[a-z0-9][a-z0-9!#$&^_.+-]{0,126}/[a-z0-9][a-z0-9!#$&^_.+-]{0,126}$");

    private final UUID id;
    private final UUID workspaceId;
    private final String originalName;
    private final long sizeBytes;
    private final String mimeType;
    private final String sha256;
    private final String objectKey;
    private final UploadStatus uploadStatus;
    private SecurityStatus securityStatus;
    /** 业务生命周期不能被重新上传或安全扫描隐式恢复。 */
    private FileLifecycleStatus lifecycleStatus = FileLifecycleStatus.ACTIVE;

    private final ContentProcessingStatus contentProcessingStatus;
    private final int storageRevision;
    private final OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;
    private final long lockVersion;

    /** 仅通过工厂或持久化重建入口创建文件，确保所有元数据经过统一校验。 */
    private ContentFile(
            UUID id,
            UUID workspaceId,
            String originalName,
            long sizeBytes,
            String mimeType,
            String sha256,
            String objectKey,
            UploadStatus uploadStatus,
            SecurityStatus securityStatus,
            ContentProcessingStatus contentProcessingStatus,
            int storageRevision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt,
            long lockVersion) {
        this.id = Objects.requireNonNull(id, "id");
        this.workspaceId = Objects.requireNonNull(workspaceId, "workspaceId");
        this.originalName = normalizeOriginalName(originalName);
        if (sizeBytes <= 0) {
            throw new InvalidFileException(DomainMessages.FILE_MUST_NOT_BE_EMPTY);
        }
        this.sizeBytes = sizeBytes;
        this.mimeType = normalizeMimeType(mimeType);
        this.sha256 = requireSha256(sha256);
        this.objectKey = requireObjectKey(objectKey);
        this.uploadStatus = Objects.requireNonNull(uploadStatus, "uploadStatus");
        this.securityStatus = Objects.requireNonNull(securityStatus, "securityStatus");
        this.contentProcessingStatus = Objects.requireNonNull(contentProcessingStatus, "contentProcessingStatus");
        if (storageRevision < 1) {
            throw new IllegalArgumentException(DomainMessages.FILE_STORAGE_REVISION_INVALID);
        }
        this.storageRevision = storageRevision;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
        this.lockVersion = lockVersion;
    }

    /** 创建一个刚上传成功、尚未进行安全扫描和内容处理的新文件对象。 */
    public static ContentFile create(
            UUID id,
            UUID workspaceId,
            String originalName,
            long sizeBytes,
            String mimeType,
            String sha256,
            String objectKey,
            OffsetDateTime now) {
        return new ContentFile(
                id,
                workspaceId,
                originalName,
                sizeBytes,
                mimeType,
                sha256,
                objectKey,
                UploadStatus.UPLOADED,
                SecurityStatus.NOT_SCANNED,
                ContentProcessingStatus.NOT_STARTED,
                1,
                now,
                now,
                0L);
    }

    /** 从持久化数据还原文件对象；兼容旧调用方，将更新时间视为创建时间。 */
    public static ContentFile reconstitute(
            UUID id,
            UUID workspaceId,
            String originalName,
            long sizeBytes,
            String mimeType,
            String sha256,
            String objectKey,
            UploadStatus uploadStatus,
            SecurityStatus securityStatus,
            ContentProcessingStatus contentProcessingStatus,
            int storageRevision,
            OffsetDateTime createdAt) {
        return reconstitute(
                id,
                workspaceId,
                originalName,
                sizeBytes,
                mimeType,
                sha256,
                objectKey,
                uploadStatus,
                securityStatus,
                contentProcessingStatus,
                storageRevision,
                createdAt,
                createdAt,
                0L);
    }

    /** 从持久化数据还原完整文件对象，包含安全状态更新元数据。 */
    public static ContentFile reconstitute(
            UUID id,
            UUID workspaceId,
            String originalName,
            long sizeBytes,
            String mimeType,
            String sha256,
            String objectKey,
            UploadStatus uploadStatus,
            SecurityStatus securityStatus,
            ContentProcessingStatus contentProcessingStatus,
            int storageRevision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt,
            long lockVersion) {
        return new ContentFile(
                id,
                workspaceId,
                originalName,
                sizeBytes,
                mimeType,
                sha256,
                objectKey,
                uploadStatus,
                securityStatus,
                contentProcessingStatus,
                storageRevision,
                createdAt,
                updatedAt,
                lockVersion);
    }

    /** 从持久化数据重建生命周期，旧工厂默认可用以保持调用兼容。 */
    public static ContentFile reconstitute(
            UUID id,
            UUID workspaceId,
            String originalName,
            long sizeBytes,
            String mimeType,
            String sha256,
            String objectKey,
            UploadStatus uploadStatus,
            SecurityStatus securityStatus,
            ContentProcessingStatus contentProcessingStatus,
            int storageRevision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt,
            long lockVersion,
            FileLifecycleStatus lifecycleStatus) {
        ContentFile file = reconstitute(
                id,
                workspaceId,
                originalName,
                sizeBytes,
                mimeType,
                sha256,
                objectKey,
                uploadStatus,
                securityStatus,
                contentProcessingStatus,
                storageRevision,
                createdAt,
                updatedAt,
                lockVersion);
        file.lifecycleStatus = Objects.requireNonNull(lifecycleStatus, "lifecycleStatus");
        return file;
    }

    /** 已物理清理摘要再次上传时使用新存储修订，保留旧文件身份与审计。 */
    public static ContentFile create(
            UUID id,
            UUID workspaceId,
            String originalName,
            long sizeBytes,
            String mimeType,
            String sha256,
            String objectKey,
            OffsetDateTime now,
            int storageRevision) {
        return new ContentFile(
                id,
                workspaceId,
                originalName,
                sizeBytes,
                mimeType,
                sha256,
                objectKey,
                UploadStatus.UPLOADED,
                SecurityStatus.NOT_SCANNED,
                ContentProcessingStatus.NOT_STARTED,
                storageRevision,
                now,
                now,
                0L);
    }

    /** 返回业务生命周期。 */
    public FileLifecycleStatus lifecycleStatus() {
        return lifecycleStatus;
    }

    /** 业务归档保留原字节，已归档请求保持幂等。 */
    public void archive(OffsetDateTime now) {
        if (lifecycleStatus == FileLifecycleStatus.DELETED) throw new IllegalStateException("已物理清理的文件不能归档");
        lifecycleStatus = FileLifecycleStatus.ARCHIVED;
        updatedAt = Objects.requireNonNull(now, "now");
    }

    /** 恢复仅改变业务状态，不改变安全扫描、许可与版本。 */
    public void restore(OffsetDateTime now) {
        if (lifecycleStatus == FileLifecycleStatus.DELETED) throw new IllegalStateException("已物理清理的文件不能恢复");
        lifecycleStatus = FileLifecycleStatus.ACTIVE;
        updatedAt = Objects.requireNonNull(now, "now");
    }

    /** 应用完成引用、保留期和二次确认检查后记录不可逆终态。 */
    public void purge(OffsetDateTime now) {
        lifecycleStatus = FileLifecycleStatus.DELETED;
        updatedAt = Objects.requireNonNull(now, "now");
    }

    /** 发布所需的文件必须可用、已确认登记且安全扫描通过。 */
    public boolean isReadyForPublication() {
        return lifecycleStatus == FileLifecycleStatus.ACTIVE
                && uploadStatus == UploadStatus.IMPORTED
                && securityStatus == SecurityStatus.CLEAN;
    }

    /** 将文件置为扫描中；允许初始、失败重试或僵死任务重新领取。 */
    public void beginSecurityScan(OffsetDateTime now) {
        if (securityStatus != SecurityStatus.NOT_SCANNED
                && securityStatus != SecurityStatus.SCAN_FAILED
                && securityStatus != SecurityStatus.SCANNING) {
            throw new IllegalStateException(DomainMessages.FILE_SECURITY_TRANSITION_INVALID);
        }
        securityStatus = SecurityStatus.SCANNING;
        updatedAt = Objects.requireNonNull(now, "now");
    }

    /** 完成扫描并记录 CLEAN 或 INFECTED 判定。 */
    public void completeSecurityScan(SecurityStatus result, OffsetDateTime now) {
        if (securityStatus != SecurityStatus.SCANNING) {
            throw new IllegalStateException(DomainMessages.FILE_SECURITY_TRANSITION_INVALID);
        }
        if (result != SecurityStatus.CLEAN && result != SecurityStatus.INFECTED) {
            throw new IllegalArgumentException("扫描结果只能是 CLEAN 或 INFECTED");
        }
        securityStatus = result;
        updatedAt = Objects.requireNonNull(now, "now");
    }

    /** 将扫描失败文件置为 SCAN_FAILED。 */
    public void failSecurityScan(OffsetDateTime now) {
        if (securityStatus != SecurityStatus.SCANNING) {
            throw new IllegalStateException(DomainMessages.FILE_SECURITY_TRANSITION_INVALID);
        }
        securityStatus = SecurityStatus.SCAN_FAILED;
        updatedAt = Objects.requireNonNull(now, "now");
    }

    /** 返回最近更新时间。 */
    public OffsetDateTime updatedAt() {
        return updatedAt;
    }

    /** 返回安全状态更新使用的乐观锁版本号。 */
    public long lockVersion() {
        return lockVersion;
    }

    /** 去除客户端路径、控制字符与首尾空白，并限制文件名长度。 */
    public static String normalizeOriginalName(String originalName) {
        String normalized = originalName == null ? "" : originalName.replace('\\', '/');
        int lastSlash = normalized.lastIndexOf('/');
        if (lastSlash >= 0) {
            normalized = normalized.substring(lastSlash + 1);
        }
        normalized = normalized.replaceAll("\\p{Cntrl}", "").trim();
        if (normalized.isEmpty()) {
            normalized = DEFAULT_FILE_NAME;
        }
        if (normalized.length() > MAX_FILE_NAME_LENGTH) {
            throw new InvalidFileException(DomainMessages.FILE_NAME_TOO_LONG);
        }
        return normalized;
    }

    /** 将 MIME 类型规范化为小写基类型；无法识别时回退为二进制流。 */
    public static String normalizeMimeType(String mimeType) {
        if (mimeType == null || mimeType.isBlank()) {
            return DEFAULT_MIME_TYPE;
        }
        String normalized = mimeType;
        int parameterIndex = normalized.indexOf(';');
        if (parameterIndex >= 0) {
            normalized = normalized.substring(0, parameterIndex);
        }
        normalized = normalized.trim().toLowerCase(Locale.ROOT);
        if (normalized.length() > MAX_MIME_TYPE_LENGTH
                || !MIME_TYPE_PATTERN.matcher(normalized).matches()) {
            return DEFAULT_MIME_TYPE;
        }
        return normalized;
    }

    /** 校验并规范化 SHA-256 摘要，只接受 64 位十六进制。 */
    public static String requireSha256(String sha256) {
        String normalized = sha256 == null ? "" : sha256.trim().toLowerCase(Locale.ROOT);
        if (!SHA256_PATTERN.matcher(normalized).matches()) {
            throw new InvalidFileException(DomainMessages.FILE_SHA256_INVALID);
        }
        return normalized;
    }

    /** 存储对象键由应用层生成，不允许为空。 */
    private static String requireObjectKey(String objectKey) {
        if (objectKey == null || objectKey.isBlank()) {
            throw new IllegalArgumentException(DomainMessages.FILE_OBJECT_KEY_REQUIRED);
        }
        return objectKey;
    }

    /** 返回文件对象 ID。 */
    public UUID id() {
        return id;
    }

    /** 返回所属工作空间 ID。 */
    public UUID workspaceId() {
        return workspaceId;
    }

    /** 返回规范化后的原始文件名。 */
    public String originalName() {
        return originalName;
    }

    /** 返回文件字节数。 */
    public long sizeBytes() {
        return sizeBytes;
    }

    /** 返回规范化后的 MIME 类型。 */
    public String mimeType() {
        return mimeType;
    }

    /** 返回小写 SHA-256 摘要。 */
    public String sha256() {
        return sha256;
    }

    /** 返回对象存储内部的唯一键，不通过 HTTP 暴露。 */
    public String objectKey() {
        return objectKey;
    }

    /** 返回上传状态。 */
    public UploadStatus uploadStatus() {
        return uploadStatus;
    }

    /** 返回安全扫描状态。 */
    public SecurityStatus securityStatus() {
        return securityStatus;
    }

    /** 返回内容处理状态。 */
    public ContentProcessingStatus contentProcessingStatus() {
        return contentProcessingStatus;
    }

    /** 返回存储修订号。 */
    public int storageRevision() {
        return storageRevision;
    }

    /** 返回文件对象创建时间。 */
    public OffsetDateTime createdAt() {
        return createdAt;
    }
}
