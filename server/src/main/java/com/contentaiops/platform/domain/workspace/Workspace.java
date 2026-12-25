package com.contentaiops.platform.domain.workspace;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 工作空间领域对象。 */
public record Workspace(UUID id, String name, String timezone, OffsetDateTime createdAt) {
}
