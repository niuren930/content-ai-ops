package com.contentaiops.platform.domain.workorder;

/** 制作单状态机。 */
public enum WorkOrderStatus {
    UNASSIGNED,
    ASSIGNED,
    IN_PROGRESS,
    IN_REVIEW,
    CHANGES_REQUESTED,
    APPROVED,
    CANCELLED,
    PUBLISHED
}
