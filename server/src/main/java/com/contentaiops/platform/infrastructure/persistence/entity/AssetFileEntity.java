package com.contentaiops.platform.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;
import java.util.UUID;

/** MyBatis-Plus 资产文件关联持久化实体，对应 asset_file 表。 */
@TableName("asset_file")
public class AssetFileEntity {
    /** 关联主键。 */
    @TableId(type = IdType.ASSIGN_UUID)
    private UUID id;
    /** 所属工作空间 ID。 */
    private UUID workspaceId;
    /** 内容资产 ID。 */
    private UUID assetId;
    /** 文件对象 ID。 */
    private UUID fileObjectId;
    /** 建立关联的用户 ID。 */
    private String createdBy;
    /** 建立关联时间。 */
    private OffsetDateTime createdAt;

    /** 获取关联主键。 */
    public UUID getId() {
        return id;
    }

    /** 设置关联主键。 */
    public void setId(UUID id) {
        this.id = id;
    }

    /** 获取工作空间 ID。 */
    public UUID getWorkspaceId() {
        return workspaceId;
    }

    /** 设置工作空间 ID。 */
    public void setWorkspaceId(UUID workspaceId) {
        this.workspaceId = workspaceId;
    }

    /** 获取资产 ID。 */
    public UUID getAssetId() {
        return assetId;
    }

    /** 设置资产 ID。 */
    public void setAssetId(UUID assetId) {
        this.assetId = assetId;
    }

    /** 获取文件对象 ID。 */
    public UUID getFileObjectId() {
        return fileObjectId;
    }

    /** 设置文件对象 ID。 */
    public void setFileObjectId(UUID fileObjectId) {
        this.fileObjectId = fileObjectId;
    }

    /** 获取创建人 ID。 */
    public String getCreatedBy() {
        return createdBy;
    }

    /** 设置创建人 ID。 */
    public void setCreatedBy(String createdBy) {
        this.createdBy = createdBy;
    }

    /** 获取创建时间。 */
    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    /** 设置创建时间。 */
    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
