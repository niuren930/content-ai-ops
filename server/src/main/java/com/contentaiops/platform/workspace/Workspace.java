package com.contentaiops.platform.workspace;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 工作空间的公开摘要。 */
public record Workspace(UUID id, String name, String timezone, OffsetDateTime createdAt) {
}

