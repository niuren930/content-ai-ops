package com.contentaiops.platform.infrastructure.persistence.entity;

import java.time.OffsetDateTime;
import java.util.UUID;

public class VersionDecisionRow {
    public UUID id;
    public UUID workspaceId;
    public UUID versionId;
    public UUID actorId;
    public String decision;
    public String reason;
    public OffsetDateTime createdAt;
    public String checks;
}
