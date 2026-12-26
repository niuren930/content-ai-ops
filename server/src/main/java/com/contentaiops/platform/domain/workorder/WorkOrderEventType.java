package com.contentaiops.platform.domain.workorder;

/** 制作单时间线事件类型。 */
public enum WorkOrderEventType {
    CREATED,
    ASSIGNED,
    ACCEPTED,
    REJECTED,
    DELIVERABLE_SUBMITTED,
    DELIVERABLE_APPROVED,
    DELIVERABLE_CHANGES_REQUESTED,
    CANCELLED,
    PUBLISHED
}
