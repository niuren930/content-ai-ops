package com.contentaiops.platform.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import java.time.OffsetDateTime;
import java.util.UUID;

/** MyBatis-Plus 内容资产持久化实体，对应 asset 表。 */
@TableName("asset")
public class AssetEntity {
    /** 主键。 */
    @TableId(type = IdType.ASSIGN_UUID)
    private UUID id;
    /** 所属工作空间 ID。 */
    private UUID workspaceId;
    /** 资产标题。 */
    private String title;
    /** 生命周期状态：DRAFT/PUBLISHED/WITHDRAWN。 */
    private String status;

    private UUID currentVersionId;

    /** 获取资产当前版本 ID。 */
    public UUID getCurrentVersionId() {
        return currentVersionId;
    }

    /** 设置资产当前版本 ID。 */
    public void setCurrentVersionId(UUID currentVersionId) {
        this.currentVersionId = currentVersionId;
    }
    /** 创建时间。 */
    private OffsetDateTime createdAt;
    /** 创建人标识（通常为用户 ID 字符串）。 */
    private String createdBy;
    /** 最近更新时间。 */
    private OffsetDateTime updatedAt;
    /** 最近更新人标识（通常为用户 ID 字符串）。 */
    private String updatedBy;
    /** 乐观锁版本号，用于并发更新控制。 */
    @Version
    private Long lockVersion;

    /** 获取资产主键。 */
    public UUID getId() {
        return id;
    }

    /** 设置资产主键。 */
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

    /** 获取资产标题。 */
    public String getTitle() {
        return title;
    }

    /** 设置资产标题。 */
    public void setTitle(String title) {
        this.title = title;
    }

    /** 获取资产状态代码。 */
    public String getStatus() {
        return status;
    }

    /** 设置资产状态代码。 */
    public void setStatus(String status) {
        this.status = status;
    }

    /** 获取创建时间。 */
    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    /** 设置创建时间。 */
    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }

    /** 获取创建人标识。 */
    public String getCreatedBy() {
        return createdBy;
    }

    /** 设置创建人标识。 */
    public void setCreatedBy(String createdBy) {
        this.createdBy = createdBy;
    }

    /** 获取最近更新时间。 */
    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    /** 设置最近更新时间。 */
    public void setUpdatedAt(OffsetDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    /** 获取最近更新人标识。 */
    public String getUpdatedBy() {
        return updatedBy;
    }

    /** 设置最近更新人标识。 */
    public void setUpdatedBy(String updatedBy) {
        this.updatedBy = updatedBy;
    }

    /** 获取乐观锁版本号。 */
    public Long getLockVersion() {
        return lockVersion;
    }

    /** 设置乐观锁版本号。 */
    public void setLockVersion(Long lockVersion) {
        this.lockVersion = lockVersion;
    }
}
