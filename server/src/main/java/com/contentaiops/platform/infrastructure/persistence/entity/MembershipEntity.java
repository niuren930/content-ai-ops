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

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public UUID getWorkspaceId() {
        return workspaceId;
    }

    public void setWorkspaceId(UUID workspaceId) {
        this.workspaceId = workspaceId;
    }

    public UUID getUserId() {
        return userId;
    }

    public void setUserId(UUID userId) {
        this.userId = userId;
    }

    public String getSubject() {
        return subject;
    }

    public void setSubject(String subject) {
        this.subject = subject;
    }

    public String getRoleCode() {
        return roleCode;
    }

    public void setRoleCode(String roleCode) {
        this.roleCode = roleCode;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }
}
