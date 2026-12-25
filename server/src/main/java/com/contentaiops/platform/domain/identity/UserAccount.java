package com.contentaiops.platform.domain.identity;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 用户账户领域对象，密码摘要只在应用层内部使用。 */
public record UserAccount(UUID id, String username, String passwordHash, String displayName, String status,
        OffsetDateTime createdAt) {
}
