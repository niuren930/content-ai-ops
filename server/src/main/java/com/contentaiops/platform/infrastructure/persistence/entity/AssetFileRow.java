package com.contentaiops.platform.infrastructure.persistence.entity;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 资产文件联表查询结果，供持久化适配器组装领域关联对象。 */
public class AssetFileRow {
    /** 关联主键。 */
    private UUID attachmentId;
    /** 关联创建人 ID 字符串。 */
    private String attachmentCreatedBy;
    /** 关联创建时间。 */
    private OffsetDateTime attachmentCreatedAt;
    /** 文件对象主键。 */
    private UUID fileId;
    /** 文件所属工作空间。 */
    private UUID workspaceId;
    /** 关联的内容资产。 */
    private UUID assetId;
    /** 文件业务生命周期，与扫描和上传状态独立。 */
    private String lifecycleStatus;
    /** 返回文件生命周期，未填充的旧测试投影默认为可用。 */
    public String getLifecycleStatus() {
        return lifecycleStatus == null ? "ACTIVE" : lifecycleStatus;
    }
    /** 设置文件生命周期。 */
    public void setLifecycleStatus(String value) {
        lifecycleStatus = value;
    }
    /** 文件最近更新时间，UTC。 */
    private OffsetDateTime fileUpdatedAt;
    /** 文件并发版本，与安全状态共用。 */
    private long fileLockVersion;
    /** 返回文件更新时间。 */
    public OffsetDateTime getFileUpdatedAt() {
        return fileUpdatedAt == null ? fileCreatedAt : fileUpdatedAt;
    }
    /** 设置文件更新时间。 */
    public void setFileUpdatedAt(OffsetDateTime value) {
        fileUpdatedAt = value;
    }
    /** 返回文件并发版本。 */
    public long getFileLockVersion() {
        return fileLockVersion;
    }
    /** 设置文件并发版本。 */
    public void setFileLockVersion(long value) {
        fileLockVersion = value;
    }

    /** 原始文件名。 */
    private String originalName;
    /** 文件字节数。 */
    private long sizeBytes;
    /** MIME 类型。 */
    private String mimeType;
    /** SHA-256 摘要。 */
    private String sha256;
    /** 对象存储键。 */
    private String objectKey;
    /** 上传状态。 */
    private String uploadStatus;
    /** 安全扫描状态。 */
    private String securityStatus;
    /** 内容处理状态。 */
    private String contentProcessingStatus;
    /** 存储修订号。 */
    private int storageRevision;
    /** 文件对象创建时间。 */
    private OffsetDateTime fileCreatedAt;

    /** 获取关联主键。 */
    public UUID getAttachmentId() {
        return attachmentId;
    }

    /** 设置关联主键。 */
    public void setAttachmentId(UUID attachmentId) {
        this.attachmentId = attachmentId;
    }

    /** 获取关联创建人字符串。 */
    public String getAttachmentCreatedBy() {
        return attachmentCreatedBy;
    }

    /** 设置关联创建人字符串。 */
    public void setAttachmentCreatedBy(String attachmentCreatedBy) {
        this.attachmentCreatedBy = attachmentCreatedBy;
    }

    /** 获取关联创建时间。 */
    public OffsetDateTime getAttachmentCreatedAt() {
        return attachmentCreatedAt;
    }

    /** 设置关联创建时间。 */
    public void setAttachmentCreatedAt(OffsetDateTime attachmentCreatedAt) {
        this.attachmentCreatedAt = attachmentCreatedAt;
    }

    /** 获取文件对象主键。 */
    public UUID getFileId() {
        return fileId;
    }

    /** 设置文件对象主键。 */
    public void setFileId(UUID fileId) {
        this.fileId = fileId;
    }

    /** 获取工作空间 ID。 */
    public UUID getWorkspaceId() {
        return workspaceId;
    }

    /** 设置工作空间 ID。 */
    public void setWorkspaceId(UUID workspaceId) {
        this.workspaceId = workspaceId;
    }

    /** 获取关联的内容资产 ID。 */
    public UUID getAssetId() {
        return assetId;
    }

    /** 设置关联的内容资产 ID。 */
    public void setAssetId(UUID assetId) {
        this.assetId = assetId;
    }

    /** 获取原始文件名。 */
    public String getOriginalName() {
        return originalName;
    }

    /** 设置原始文件名。 */
    public void setOriginalName(String originalName) {
        this.originalName = originalName;
    }

    /** 获取文件字节数。 */
    public long getSizeBytes() {
        return sizeBytes;
    }

    /** 设置文件字节数。 */
    public void setSizeBytes(long sizeBytes) {
        this.sizeBytes = sizeBytes;
    }

    /** 获取 MIME 类型。 */
    public String getMimeType() {
        return mimeType;
    }

    /** 设置 MIME 类型。 */
    public void setMimeType(String mimeType) {
        this.mimeType = mimeType;
    }

    /** 获取 SHA-256 摘要。 */
    public String getSha256() {
        return sha256;
    }

    /** 设置 SHA-256 摘要。 */
    public void setSha256(String sha256) {
        this.sha256 = sha256;
    }

    /** 获取对象存储键。 */
    public String getObjectKey() {
        return objectKey;
    }

    /** 设置对象存储键。 */
    public void setObjectKey(String objectKey) {
        this.objectKey = objectKey;
    }

    /** 获取上传状态。 */
    public String getUploadStatus() {
        return uploadStatus;
    }

    /** 设置上传状态。 */
    public void setUploadStatus(String uploadStatus) {
        this.uploadStatus = uploadStatus;
    }

    /** 获取安全扫描状态。 */
    public String getSecurityStatus() {
        return securityStatus;
    }

    /** 设置安全扫描状态。 */
    public void setSecurityStatus(String securityStatus) {
        this.securityStatus = securityStatus;
    }

    /** 获取内容处理状态。 */
    public String getContentProcessingStatus() {
        return contentProcessingStatus;
    }

    /** 设置内容处理状态。 */
    public void setContentProcessingStatus(String contentProcessingStatus) {
        this.contentProcessingStatus = contentProcessingStatus;
    }

    /** 获取存储修订号。 */
    public int getStorageRevision() {
        return storageRevision;
    }

    /** 设置存储修订号。 */
    public void setStorageRevision(int storageRevision) {
        this.storageRevision = storageRevision;
    }

    /** 获取文件创建时间。 */
    public OffsetDateTime getFileCreatedAt() {
        return fileCreatedAt;
    }

    /** 设置文件创建时间。 */
    public void setFileCreatedAt(OffsetDateTime fileCreatedAt) {
        this.fileCreatedAt = fileCreatedAt;
    }
}
