package com.contentaiops.platform.domain.identity;

import java.util.UUID;

/** 用户公开信息，不包含密码摘要等敏感字段。 */
public record UserSummary(UUID id, String username, String displayName, UserStatus status) {}
