package com.contentaiops.platform.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;
import java.util.UUID;

/** MyBatis-Plus 用户账户持久化实体，对应 user_account 表。 */
@TableName("user_account")
public class UserAccountEntity {
    /** 主键。 */
    @TableId(type = IdType.ASSIGN_UUID)
    private UUID id;
    /** 登录名，全局唯一。 */
    private String username;
    /** 密码摘要，不保存明文密码。 */
    private String passwordHash;
    /** 展示名称。 */
    private String displayName;
    /** 账户状态，ACTIVE 表示可登录。 */
    private String status;
    /** 创建时间。 */
    private OffsetDateTime createdAt;
    /** 最近更新时间。 */
    private OffsetDateTime updatedAt;

    /** 获取用户账户主键。 */
    public UUID getId() {
        return id;
    }

    /** 设置用户账户主键。 */
    public void setId(UUID id) {
        this.id = id;
    }

    /** 获取登录名。 */
    public String getUsername() {
        return username;
    }

    /** 设置登录名。 */
    public void setUsername(String username) {
        this.username = username;
    }

    /** 获取密码摘要。 */
    public String getPasswordHash() {
        return passwordHash;
    }

    /** 设置密码摘要。 */
    public void setPasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    /** 获取展示名称。 */
    public String getDisplayName() {
        return displayName;
    }

    /** 设置展示名称。 */
    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    /** 获取账户状态代码。 */
    public String getStatus() {
        return status;
    }

    /** 设置账户状态代码。 */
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

    /** 获取最近更新时间。 */
    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    /** 设置最近更新时间。 */
    public void setUpdatedAt(OffsetDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
