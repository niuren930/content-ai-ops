package com.contentaiops.platform.domain.workorder;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 制作单时间线追加事件。 */
public record WorkOrderEvent(
        UUID id,
        UUID workspaceId,
        UUID workOrderId,
        UUID actorId,
        WorkOrderEventType eventType,
        String detail,
        OffsetDateTime createdAt) {

    public static WorkOrderEvent create(
            UUID workspaceId,
            UUID workOrderId,
            UUID actorId,
            WorkOrderEventType eventType,
            String detail,
            OffsetDateTime now) {
        String normalized = detail == null ? "" : detail.trim();
        if (normalized.length() > 1000) throw new IllegalArgumentException("事件说明不能超过 1000 个字符");
        return new WorkOrderEvent(UUID.randomUUID(), workspaceId, workOrderId, actorId, eventType, normalized, now);
    }
}
