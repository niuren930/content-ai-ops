package com.contentaiops.platform.interfaces.rest.workorder.dto;

import com.contentaiops.platform.application.extension.IndustryQuality.History;
import com.contentaiops.platform.application.workorder.*;
import com.contentaiops.platform.domain.asset.SourceLicense;
import com.contentaiops.platform.domain.workorder.*;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 制作单接口响应集合。 */
public final class WorkOrderResponses {
    /** 工具类私有构造器，禁止实例化。 */
    private WorkOrderResponses() {}

    /** 制作单展示视图响应。 */
    public record WorkOrderViewResponse(
            UUID id,
            UUID workspaceId,
            UUID planId,
            UUID requirementId,
            UUID requirementRevisionId,
            UUID coverageRunId,
            UUID gapId,
            WorkOrderPath path,
            String title,
            String typeCode,
            /** 制作单源需求的业务字段快照。 */
            Map<String, String> businessFields,
            /** 制作单所用的不可变类型修订。 */
            com.contentaiops.platform.domain.asset.ContentTypeRule typeRule,
            String formatSpec,
            int quantity,
            String purpose,
            String audience,
            String channel,
            String region,
            OffsetDateTime useFrom,
            OffsetDateTime useUntil,
            UUID assigneeId,
            String assigneeDisplayName,
            UUID reviewerId,
            String reviewerDisplayName,
            OffsetDateTime dueAt,
            OffsetDateTime requirementDeadlineAt,
            List<String> acceptanceItems,
            UUID stagingAssetId,
            UUID targetAssetId,
            WorkOrderStatus status,
            UUID currentDeliverableId,
            UUID approvedDeliverableId,
            UUID publishedVersionId,
            String rejectedReason,
            String cancelReason,
            OffsetDateTime acceptedAt,
            OffsetDateTime submittedAt,
            OffsetDateTime approvedAt,
            OffsetDateTime publishedAt,
            UUID createdBy,
            OffsetDateTime createdAt,
            UUID updatedBy,
            OffsetDateTime updatedAt,
            long lockVersion) {
        /** 将制作单展示视图映射为接口响应模型。 */
        public static WorkOrderViewResponse from(WorkOrderView value) {
            WorkOrder order = value.order();
            return new WorkOrderViewResponse(
                    order.id(),
                    order.workspaceId(),
                    order.planId(),
                    order.requirementId(),
                    order.requirementRevisionId(),
                    order.coverageRunId(),
                    order.gapId(),
                    order.path(),
                    order.title(),
                    order.typeCode(),
                    order.businessFields(),
                    order.typeRule(),
                    order.formatSpec(),
                    order.quantity(),
                    order.purpose(),
                    order.audience(),
                    order.channel(),
                    order.region(),
                    order.useFrom(),
                    order.useUntil(),
                    order.assigneeId(),
                    value.assigneeDisplayName(),
                    order.reviewerId(),
                    value.reviewerDisplayName(),
                    order.dueAt(),
                    order.requirementDeadlineAt(),
                    order.acceptanceItems(),
                    order.stagingAssetId(),
                    order.targetAssetId(),
                    order.status(),
                    order.currentDeliverableId(),
                    order.approvedDeliverableId(),
                    order.publishedVersionId(),
                    order.rejectedReason(),
                    order.cancelReason(),
                    order.acceptedAt(),
                    order.submittedAt(),
                    order.approvedAt(),
                    order.publishedAt(),
                    order.createdBy(),
                    order.createdAt(),
                    order.updatedBy(),
                    order.updatedAt(),
                    order.lockVersion());
        }
    }

    /** 不可变稿件版本响应。 */
    public record Deliverable(
            UUID id,
            UUID workOrderId,
            int submissionNumber,
            String title,
            List<UUID> fileIds,
            Map<UUID, String> fileDigests,
            SourceLicense sourceLicense,
            Map<String, String> evidence,
            String notes,
            /** 本次审核所依据的完整行业字段。 */
            Map<String, String> businessFields,
            DeliverableStatus status,
            UUID submittedBy,
            OffsetDateTime submittedAt,
            long lockVersion) {
        /** 将不可变稿件版本领域对象映射为响应模型。 */
        public static Deliverable from(DeliverableVersion value) {
            return new Deliverable(
                    value.id(),
                    value.workOrderId(),
                    value.submissionNumber(),
                    value.title(),
                    value.fileIds(),
                    value.fileDigests(),
                    value.sourceLicense(),
                    value.evidence(),
                    value.notes(),
                    value.businessFields(),
                    value.status(),
                    value.submittedBy(),
                    value.submittedAt(),
                    value.lockVersion());
        }
    }

    /** 稿件审核决定响应。 */
    public record Review(
            UUID id,
            UUID workOrderId,
            UUID deliverableId,
            UUID reviewerId,
            boolean approved,
            String reason,
            Map<String, ReviewCheck> checks,
            OffsetDateTime createdAt) {
        /** 将审核决定领域对象映射为响应模型。 */
        public static Review from(DeliverableReview value) {
            return new Review(
                    value.id(),
                    value.workOrderId(),
                    value.deliverableId(),
                    value.reviewerId(),
                    value.approved(),
                    value.reason(),
                    value.checks(),
                    value.createdAt());
        }
    }

    /** 制作单时间线事件响应。 */
    public record TimelineEvent(
            UUID id, UUID actorId, WorkOrderEventType eventType, String detail, OffsetDateTime createdAt) {
        /** 将制作单时间线事件领域对象映射为响应模型。 */
        public static TimelineEvent from(WorkOrderEvent value) {
            return new TimelineEvent(value.id(), value.actorId(), value.eventType(), value.detail(), value.createdAt());
        }
    }

    /** 制作单详情响应，包含稿件、审核和时间线。 */
    public record Detail(
            WorkOrderViewResponse order,
            List<Deliverable> deliverables,
            List<Review> reviews,
            List<TimelineEvent> timeline,
            /** 按稿件标识分组的行业检查记录。 */
            Map<UUID, List<History>> qualityChecks) {
        /** 将制作单详情聚合映射为响应模型。 */
        public static Detail from(WorkOrderDetail value) {
            return new Detail(
                    WorkOrderViewResponse.from(value.order()),
                    value.deliverables().stream().map(Deliverable::from).toList(),
                    value.reviews().stream().map(Review::from).toList(),
                    value.events().stream().map(TimelineEvent::from).toList(),
                    value.qualityChecks());
        }
    }

    /** 可分派成员候选响应，包含制作与审核能力标记。 */
    public record Candidate(UUID userId, String username, String displayName, boolean canProduce, boolean canReview) {
        /** 将制作单候选成员映射为响应模型。 */
        public static Candidate from(WorkOrderCandidate value) {
            return new Candidate(
                    value.userId(), value.username(), value.displayName(), value.canProduce(), value.canReview());
        }
    }
}
