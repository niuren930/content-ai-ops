package com.contentaiops.platform.workspace;

import java.time.OffsetDateTime;
import java.util.UUID;

public record Workspace(UUID id, String name, String timezone, OffsetDateTime createdAt) {
}

