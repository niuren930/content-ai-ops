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

    /** 创建制作单时间线事件：记录操作人、事件类型与说明，说明为空时置空串并限制最长 1000 字符。 */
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
