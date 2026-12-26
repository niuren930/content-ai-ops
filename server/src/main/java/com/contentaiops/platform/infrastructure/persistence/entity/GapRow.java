package com.contentaiops.platform.infrastructure.persistence.entity;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 持续缺口持久化行。 */
public class GapRow {
    public UUID id;
    public UUID workspaceId;
    public UUID planId;
    public UUID requirementId;
    public UUID requirementRevisionId;
    public UUID latestRunId;
    public String stableKey;
    public String audience;
    public String status;
    public int episode;
    public int missingQuantity;
    public int reservedQuantity;
    public int fulfilledQuantity;
    public OffsetDateTime lastClosedAt;
    public OffsetDateTime closedAt;
    public OffsetDateTime createdAt;
    public OffsetDateTime updatedAt;
    public long lockVersion;
}
