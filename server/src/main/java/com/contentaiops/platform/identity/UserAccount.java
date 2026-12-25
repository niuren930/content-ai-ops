package com.contentaiops.platform.identity;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 用户账户的内部表示；密码摘要不会直接序列化到 API。 */
public record UserAccount(UUID id, String username, String passwordHash, String displayName, String status,
        OffsetDateTime createdAt) {
}

