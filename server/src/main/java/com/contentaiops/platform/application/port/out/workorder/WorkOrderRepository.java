package com.contentaiops.platform.application.port.out.workorder;

import com.contentaiops.platform.domain.workorder.*;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 制作单、不可变稿件、审核和时间线持久化端口。 */
public interface WorkOrderRepository {
    void lockWorkOrder(UUID workspaceId, UUID workOrderId);

    Optional<WorkOrder> find(UUID workspaceId, UUID workOrderId);

    Optional<WorkOrder> findByRequest(UUID workspaceId, UUID actorId, UUID requestKey);

    List<WorkOrder> list(
            UUID workspaceId, UUID actorId, String readScope, WorkOrderStatus status, long offset, int limit);

    void create(WorkOrder workOrder);

    void update(WorkOrder workOrder);

    Optional<DeliverableVersion> findDeliverable(UUID workspaceId, UUID workOrderId, UUID deliverableId);

    Optional<DeliverableVersion> findDeliverableByRequest(
            UUID workspaceId, UUID workOrderId, UUID submittedBy, UUID requestKey);

    List<DeliverableVersion> listDeliverables(UUID workspaceId, UUID workOrderId);

    int nextSubmissionNumber(UUID workspaceId, UUID workOrderId);

    void createDeliverable(DeliverableVersion deliverable);

    void updateDeliverable(DeliverableVersion deliverable);

    Optional<DeliverableReview> findReview(UUID workspaceId, UUID deliverableId);

    List<DeliverableReview> listReviews(UUID workspaceId, UUID workOrderId);

    void createReview(DeliverableReview review);

    void appendEvent(WorkOrderEvent event);

    List<WorkOrderEvent> listEvents(UUID workspaceId, UUID workOrderId);
}
