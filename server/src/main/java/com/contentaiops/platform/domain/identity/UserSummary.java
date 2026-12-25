package com.contentaiops.platform.domain.identity;

import java.util.UUID;

/**
 * 用户公开信息，不包含密码摘要等敏感字段。
 *
 * @param id 用户 ID
 * @param username 登录名
 * @param displayName 展示名称
 * @param status 账户状态
 */
public record UserSummary(UUID id, String username, String displayName, UserStatus status) {}
