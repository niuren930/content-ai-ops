package com.contentaiops.platform.domain.identity;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * 用户账户领域对象。
 *
 * <p>密码摘要只在认证用例内使用；对外暴露时必须转换为 {@link UserSummary}，避免摘要泄漏到接口层。
 */
public record UserAccount(
        UUID id,
        String username,
        String passwordHash,
        String displayName,
        UserStatus status,
        OffsetDateTime createdAt) {

    /** 创建一个处于 ACTIVE 状态的新账户。 */
    public static UserAccount create(String username, String passwordHash, String displayName, OffsetDateTime now) {
        return new UserAccount(UUID.randomUUID(), username, passwordHash, displayName, UserStatus.ACTIVE, now);
    }

    /** 账户是否允许登录。 */
    public boolean isActive() {
        return status == UserStatus.ACTIVE;
    }

    /** 返回不包含密码摘要的公开视图。 */
    public UserSummary toSummary() {
        return new UserSummary(id, username, displayName, status);
    }

    /** 输出脱敏账户摘要，明确排除密码摘要。 */
    @Override
    public String toString() {
        return "UserAccount[id=" + id + ", username=" + username + ", displayName=" + displayName + ", status=" + status
                + "]";
    }
}
