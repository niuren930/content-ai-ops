package com.contentaiops.platform.identity;

import java.time.OffsetDateTime;
import java.util.UUID;

public record UserAccount(UUID id, String username, String passwordHash, String displayName, String status,
        OffsetDateTime createdAt) {
}

