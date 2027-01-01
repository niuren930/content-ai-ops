package com.contentaiops.platform.application.workorder;

import com.contentaiops.platform.application.extension.IndustryQuality.History;
import com.contentaiops.platform.domain.workorder.DeliverableReview;
import com.contentaiops.platform.domain.workorder.DeliverableVersion;
import com.contentaiops.platform.domain.workorder.WorkOrderEvent;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 制作单详情聚合，包含全部稿件版本、历史审核决定和时间线。 */
public record WorkOrderDetail(
        WorkOrderView order,
        List<DeliverableVersion> deliverables,
        List<DeliverableReview> reviews,
        List<WorkOrderEvent> events,
        /** 按稿件标识分组的行业检查记录。 */
        Map<UUID, List<History>> qualityChecks) {
    /** 将稿件版本、审核决定和时间线列表复制为不可变集合。 */
    public WorkOrderDetail {
        deliverables = List.copyOf(deliverables);
        reviews = List.copyOf(reviews);
        events = List.copyOf(events);
        qualityChecks = Map.copyOf(qualityChecks);
    }
}
