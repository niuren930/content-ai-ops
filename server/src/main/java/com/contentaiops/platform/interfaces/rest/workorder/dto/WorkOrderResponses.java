package com.contentaiops.platform.interfaces.rest.workorder.dto;

import com.contentaiops.platform.application.workorder.*;
import com.contentaiops.platform.domain.asset.SourceLicense;
import com.contentaiops.platform.domain.workorder.*;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 制作单接口响应集合。 */
public final class WorkOrderResponses {
    private WorkOrderResponses() {}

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
            DeliverableStatus status,
            UUID submittedBy,
            OffsetDateTime submittedAt,
            long lockVersion) {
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
                    value.status(),
                    value.submittedBy(),
                    value.submittedAt(),
                    value.lockVersion());
        }
    }

    public record Review(
            UUID id,
            UUID workOrderId,
            UUID deliverableId,
            UUID reviewerId,
            boolean approved,
            String reason,
            Map<String, ReviewCheck> checks,
            OffsetDateTime createdAt) {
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

    public record TimelineEvent(
            UUID id, UUID actorId, WorkOrderEventType eventType, String detail, OffsetDateTime createdAt) {
        public static TimelineEvent from(WorkOrderEvent value) {
            return new TimelineEvent(value.id(), value.actorId(), value.eventType(), value.detail(), value.createdAt());
        }
    }

    public record Detail(
            WorkOrderViewResponse order,
            List<Deliverable> deliverables,
            List<Review> reviews,
            List<TimelineEvent> timeline) {
        public static Detail from(WorkOrderDetail value) {
            return new Detail(
                    WorkOrderViewResponse.from(value.order()),
                    value.deliverables().stream().map(Deliverable::from).toList(),
                    value.reviews().stream().map(Review::from).toList(),
                    value.events().stream().map(TimelineEvent::from).toList());
        }
    }

    public record Candidate(UUID userId, String username, String displayName, boolean canProduce, boolean canReview) {
        public static Candidate from(WorkOrderCandidate value) {
            return new Candidate(
                    value.userId(), value.username(), value.displayName(), value.canProduce(), value.canReview());
        }
    }
}
