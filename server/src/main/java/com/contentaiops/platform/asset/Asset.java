package com.contentaiops.platform.asset;

import java.time.OffsetDateTime;
import java.util.UUID;

public record Asset(UUID id, UUID workspaceId, String title, String status, OffsetDateTime createdAt) {
}

