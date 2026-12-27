package com.contentaiops.platform.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;
import java.util.UUID;

/** MyBatis-Plus 文件对象持久化实体，对应 file_object 表。 */
@TableName("file_object")
public class ContentFileEntity {
    /** 主键。 */
    @TableId(type = IdType.ASSIGN_UUID)
    private UUID id;
    /** 所属工作空间 ID。 */
    private UUID workspaceId;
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

    /** 原始文件名。 */
    private String originalName;
    /** 文件字节数。 */
    private long sizeBytes;
    /** 规范化 MIME 类型。 */
    private String mimeType;
    /** 文件内容 SHA-256 摘要。 */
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
    /** 创建时间。 */
    private OffsetDateTime createdAt;
    /** 最近更新时间。 */
    private OffsetDateTime updatedAt;
    /** 乐观锁版本号。 */
    private long lockVersion;

    /** 获取主键。 */
    public UUID getId() {
        return id;
    }

    /** 设置主键。 */
    public void setId(UUID id) {
        this.id = id;
    }

    /** 获取所属工作空间 ID。 */
    public UUID getWorkspaceId() {
        return workspaceId;
    }

    /** 设置所属工作空间 ID。 */
    public void setWorkspaceId(UUID workspaceId) {
        this.workspaceId = workspaceId;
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

    /** 获取创建时间。 */
    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    /** 设置创建时间。 */
    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }

    /** 获取最近更新时间。 */
    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    /** 设置最近更新时间。 */
    public void setUpdatedAt(OffsetDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    /** 获取乐观锁版本号。 */
    public long getLockVersion() {
        return lockVersion;
    }

    /** 设置乐观锁版本号。 */
    public void setLockVersion(long lockVersion) {
        this.lockVersion = lockVersion;
    }
}
