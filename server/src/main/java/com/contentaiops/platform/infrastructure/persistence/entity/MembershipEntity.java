package com.contentaiops.platform.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;
import java.util.UUID;

/** MyBatis-Plus 工作空间成员持久化实体，对应 membership 表。 */
@TableName("membership")
public class MembershipEntity {
    /** 主键。 */
    @TableId(type = IdType.ASSIGN_UUID)
    private UUID id;
    /** 所属工作空间 ID。 */
    private UUID workspaceId;
    /** 成员用户账户 ID。 */
    private UUID userId;
    /** 成员主体标识，当前写入用户 ID 字符串。 */
    private String subject;
    /** 角色代码：OWNER/ADMIN/OPERATOR/PRODUCER/REVIEWER/VIEWER。 */
    private String roleCode;

    private Long lockVersion;
    /** 查询时附带的组织单位标识，归属关系单独持久化。 */
    @TableField(exist = false)
    public UUID unitId;

    @TableField(exist = false)
    private String roleCodes;
    /** 非表字段，由成员查询聚合并匹配受众组。 */
    @TableField(exist = false)
    private String audienceGroups;
    /** 成员状态，ACTIVE 表示有效成员。 */
    private String status;
    /** 创建时间。 */
    private OffsetDateTime createdAt;
    /** 成员登录名（非表字段，由成员查询关联 user_account 表填充）。 */
    @TableField(exist = false)
    private String username;
    /** 成员展示名称（非表字段，由成员查询关联 user_account 表填充）。 */
    @TableField(exist = false)
    private String displayName;

    /** 空间已启用的模块，以英文逗号分隔。 */
    @TableField(exist = false)
    private String enabledFeatures;

    /** 读取实际功能集。 */
    public String getEnabledFeatures() {
        return enabledFeatures;
    }

    /** 保存实际功能集。 */
    public void setEnabledFeatures(String enabledFeatures) {
        this.enabledFeatures = enabledFeatures;
    }

    /** 获取成员关系主键。 */
    public UUID getId() {
        return id;
    }

    /** 设置成员关系主键。 */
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

    /** 获取成员用户 ID。 */
    public UUID getUserId() {
        return userId;
    }

    /** 设置成员用户 ID。 */
    public void setUserId(UUID userId) {
        this.userId = userId;
    }

    /** 获取成员主体标识。 */
    public String getSubject() {
        return subject;
    }

    /** 设置成员主体标识。 */
    public void setSubject(String subject) {
        this.subject = subject;
    }

    /** 获取成员角色代码。 */
    public String getRoleCode() {
        return roleCode;
    }

    /** 设置成员角色代码。 */
    public void setRoleCode(String roleCode) {
        this.roleCode = roleCode;
    }

    /** 获取乐观锁版本号。 */
    public Long getLockVersion() {
        return lockVersion;
    }

    /** 设置乐观锁版本号。 */
    public void setLockVersion(Long lockVersion) {
        this.lockVersion = lockVersion;
    }

    /** 获取逗号拼接的角色代码列表（非表字段）。 */
    public String getRoleCodes() {
        return roleCodes;
    }

    /** 设置逗号拼接的角色代码列表（非表字段）。 */
    public void setRoleCodes(String roleCodes) {
        this.roleCodes = roleCodes;
    }

    /** 获取逗号拼接的受众组列表（非表字段）。 */
    public String getAudienceGroups() {
        return audienceGroups;
    }

    /** 设置逗号拼接的受众组列表（非表字段）。 */
    public void setAudienceGroups(String audienceGroups) {
        this.audienceGroups = audienceGroups;
    }

    /** 当前成员显式拒绝的权限代码，以逗号分隔。 */
    @com.baomidou.mybatisplus.annotation.TableField(exist = false)
    private String deniedPermissions;

    /** 读取查询聚合的拒绝权限。 */
    public String getDeniedPermissions() {
        return deniedPermissions;
    }

    /** 填充查询聚合的拒绝权限。 */
    public void setDeniedPermissions(String value) {
        deniedPermissions = value;
    }

    /** 获取成员状态代码。 */
    public String getStatus() {
        return status;
    }

    /** 设置成员状态代码。 */
    public void setStatus(String status) {
        this.status = status;
    }

    /** 获取成员关系创建时间。 */
    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    /** 设置成员关系创建时间。 */
    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }

    /** 获取关联查询填充的用户登录名。 */
    public String getUsername() {
        return username;
    }

    /** 设置关联查询填充的用户登录名。 */
    public void setUsername(String username) {
        this.username = username;
    }

    /** 获取关联查询填充的用户展示名称。 */
    public String getDisplayName() {
        return displayName;
    }

    /** 设置关联查询填充的用户展示名称。 */
    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }
}
