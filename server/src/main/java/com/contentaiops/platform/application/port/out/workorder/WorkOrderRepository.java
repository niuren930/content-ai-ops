package com.contentaiops.platform.application.port.out.workorder;

import com.contentaiops.platform.domain.workorder.*;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 制作单、不可变稿件、审核和时间线持久化端口。 */
public interface WorkOrderRepository {
    /** 对制作单加行级锁，串行化状态流转与稿件操作。 */
    void lockWorkOrder(UUID workspaceId, UUID workOrderId);

    /** 按工作空间与制作单标识查询制作单。 */
    Optional<WorkOrder> find(UUID workspaceId, UUID workOrderId);

    /** 按创建人与幂等键查询制作单。 */
    Optional<WorkOrder> findByRequest(UUID workspaceId, UUID actorId, UUID requestKey);

    /** 按可见范围与状态分页查询制作单；readScope 为 ALL 或逗号分隔的角色范围标识。 */
    List<WorkOrder> list(
            UUID workspaceId,
            UUID actorId,
            String readScope,
            WorkOrderStatus status,
            Priority priority,
            long offset,
            int limit);

    /** 仅对已经允许读取的制作单排序，不能扩张对象范围。 */
    record Priority(
            /** 可以分派未分派的制作单。 */
            boolean manage,
            /** 可以接单及交付本人负责的稿件。 */
            boolean execute,
            /** 可以审核指定本人审校的稿件。 */
            boolean review,
            /** 可以发布已审核稿件。 */
            boolean publish) {
        /** 使用扣除显式拒绝和关闭模块后的有效权限。 */
        public static Priority forMember(com.contentaiops.platform.domain.workspace.WorkspaceMembership member) {
            return new Priority(
                    member.allows(WorkspacePermission.WORK_ORDER_MANAGE),
                    member.allows(WorkspacePermission.WORK_ORDER_EXECUTE),
                    member.allows(WorkspacePermission.WORK_ORDER_REVIEW),
                    member.allows(WorkspacePermission.ASSET_PUBLISH));
        }
    }

    /** 保存新建制作单。 */
    void create(WorkOrder workOrder);

    /** 更新制作单状态及乐观锁版本。 */
    void update(WorkOrder workOrder);

    /** 查询制作单下指定稿件版本。 */
    Optional<DeliverableVersion> findDeliverable(UUID workspaceId, UUID workOrderId, UUID deliverableId);

    /** 按提交人与幂等键查询稿件版本。 */
    Optional<DeliverableVersion> findDeliverableByRequest(
            UUID workspaceId, UUID workOrderId, UUID submittedBy, UUID requestKey);

    /** 按提交顺序列出制作单的全部稿件版本。 */
    List<DeliverableVersion> listDeliverables(UUID workspaceId, UUID workOrderId);

    /** 生成制作单内下一个稿件提交序号。 */
    int nextSubmissionNumber(UUID workspaceId, UUID workOrderId);

    /** 保存不可变稿件版本。 */
    void createDeliverable(DeliverableVersion deliverable);

    /** 更新稿件版本的审核状态。 */
    void updateDeliverable(DeliverableVersion deliverable);

    /** 查询稿件对应的审核决定。 */
    Optional<DeliverableReview> findReview(UUID workspaceId, UUID deliverableId);

    /** 列出制作单的全部审核记录。 */
    List<DeliverableReview> listReviews(UUID workspaceId, UUID workOrderId);

    /** 保存审核决定。 */
    void createReview(DeliverableReview review);

    /** 追加制作单时间线事件。 */
    void appendEvent(WorkOrderEvent event);

    /** 按时间顺序列出制作单的时间线事件。 */
    List<WorkOrderEvent> listEvents(UUID workspaceId, UUID workOrderId);
}
