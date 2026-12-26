package com.contentaiops.platform.infrastructure.persistence.entity;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 稿件逐项审核记录持久化行。 */
public class DeliverableReviewRow {
    public UUID id;
    public UUID workspaceId;
    public UUID workOrderId;
    public UUID deliverableId;
    public UUID reviewerId;
    public boolean approved;
    public String reason;
    public String checks;
    public OffsetDateTime createdAt;
}
