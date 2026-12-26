package com.contentaiops.platform.infrastructure.persistence.entity;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 制作单时间线事件持久化行。 */
public class WorkOrderEventRow {
    public UUID id;
    public UUID workspaceId;
    public UUID workOrderId;
    public UUID actorId;
    public String eventType;
    public String detail;
    public OffsetDateTime createdAt;
}
