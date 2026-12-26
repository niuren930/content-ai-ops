package com.contentaiops.platform.domain.asset;

import java.time.OffsetDateTime;
import java.util.UUID;

public record VersionDecision(
        UUID id,
        UUID workspaceId,
        UUID versionId,
        UUID actorId,
        String decision,
        String reason,
        OffsetDateTime createdAt,
        java.util.Map<String, Boolean> checks) {
    public VersionDecision {
        checks = java.util.Map.copyOf(checks);
    }
}
