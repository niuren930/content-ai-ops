package com.contentaiops.platform.domain.workspace;

import java.util.UUID;

/** 用于送审选择的最小身份信息，不返回成员授权配置或用户名。 */
public record UserReviewer(UUID id, String displayName) {}
