package com.contentaiops.platform.infrastructure.persistence.entity;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 制作单持久化行。 */
public class WorkOrderRow {
    public UUID id;
    public UUID workspaceId;
    public UUID planId;
    public UUID requirementId;
    public UUID requirementRevisionId;
    public UUID coverageRunId;
    public UUID gapId;
    public UUID requestKey;
    public String path;
    public String title;
    public String typeCode;
    public String formatSpec;
    public int quantity;
    public String purpose;
    public String audience;
    public String channel;
    public String region;
    public OffsetDateTime useFrom;
    public OffsetDateTime useUntil;
    public UUID assigneeId;
    public UUID reviewerId;
    public OffsetDateTime dueAt;
    public OffsetDateTime requirementDeadlineAt;
    public String acceptanceItems;
    public UUID stagingAssetId;
    public UUID targetAssetId;
    public String status;
    public UUID currentDeliverableId;
    public UUID approvedDeliverableId;
    public UUID publishedVersionId;
    public String rejectedReason;
    public String cancelReason;
    public OffsetDateTime acceptedAt;
    public OffsetDateTime submittedAt;
    public OffsetDateTime approvedAt;
    public OffsetDateTime publishedAt;
    public UUID createdBy;
    public OffsetDateTime createdAt;
    public UUID updatedBy;
    public OffsetDateTime updatedAt;
    public long lockVersion;
}
