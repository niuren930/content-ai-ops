package com.contentaiops.platform.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;
import java.util.UUID;

/** MyBatis-Plus 工作空间持久化实体，对应 workspace 表。 */
@TableName("workspace")
public class WorkspaceEntity {
    /** 主键。 */
    @TableId(type = IdType.ASSIGN_UUID)
    private UUID id;
    /** 工作空间名称。 */
    private String name;
    /** 默认时区（IANA 时区名，如 Asia/Shanghai）。 */
    private String timezone;
    /** 创建时间。 */
    private OffsetDateTime createdAt;
    /** 创建人标识（通常为用户 ID 字符串）。 */
    private String createdBy;
    /** 最近更新时间。 */
    private OffsetDateTime updatedAt;
    /** 最近更新人标识（通常为用户 ID 字符串）。 */
    private String updatedBy;
    /** 乐观锁版本号，用于并发更新控制。 */
    private Long lockVersion;

    /** 空间已启用的模块，以英文逗号分隔。 */
    private String enabledFeatures;

    /** 读取实际功能集。 */
    public String getEnabledFeatures() {
        return enabledFeatures;
    }

    /** 保存实际功能集。 */
    public void setEnabledFeatures(String enabledFeatures) {
        this.enabledFeatures = enabledFeatures;
    }

    /** 创建时所用的模板代码，不随功能调整改变。 */
    private String templateCode;

    /** 获取初始场景。 */
    public String getTemplateCode() {
        return templateCode;
    }

    /** 仅在创建时记录场景。 */
    public void setTemplateCode(String templateCode) {
        this.templateCode = templateCode;
    }

    /** 当前空间模式。 */
    private String workspaceMode;

    /** 读取模式。 */
    public String getWorkspaceMode() {
        return workspaceMode;
    }

    /** 写入模式。 */
    public void setWorkspaceMode(String workspaceMode) {
        this.workspaceMode = workspaceMode;
    }

    /** 获取工作空间主键。 */
    public UUID getId() {
        return id;
    }

    /** 设置工作空间主键。 */
    public void setId(UUID id) {
        this.id = id;
    }

    /** 获取工作空间名称。 */
    public String getName() {
        return name;
    }

    /** 设置工作空间名称。 */
    public void setName(String name) {
        this.name = name;
    }

    /** 获取默认时区。 */
    public String getTimezone() {
        return timezone;
    }

    /** 设置默认时区。 */
    public void setTimezone(String timezone) {
        this.timezone = timezone;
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
