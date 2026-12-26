package com.contentaiops.platform.application.workorder;

import com.contentaiops.platform.domain.workorder.DeliverableReview;
import com.contentaiops.platform.domain.workorder.DeliverableVersion;
import com.contentaiops.platform.domain.workorder.WorkOrderEvent;
import java.util.List;

/** 制作单详情聚合，包含全部稿件版本、历史审核决定和时间线。 */
public record WorkOrderDetail(
        WorkOrderView order,
        List<DeliverableVersion> deliverables,
        List<DeliverableReview> reviews,
        List<WorkOrderEvent> events) {
    public WorkOrderDetail {
        deliverables = List.copyOf(deliverables);
        reviews = List.copyOf(reviews);
        events = List.copyOf(events);
    }
}
