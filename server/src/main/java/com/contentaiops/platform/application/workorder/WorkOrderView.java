package com.contentaiops.platform.application.workorder;

import com.contentaiops.platform.domain.workorder.WorkOrder;

/** 制作单和受派成员展示名。 */
public record WorkOrderView(WorkOrder order, String assigneeDisplayName, String reviewerDisplayName) {}
