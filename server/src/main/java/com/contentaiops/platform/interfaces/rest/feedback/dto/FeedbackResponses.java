package com.contentaiops.platform.interfaces.rest.feedback.dto;

import com.contentaiops.platform.application.feedback.FeedbackDetail;
import com.contentaiops.platform.domain.feedback.Feedback;
import com.contentaiops.platform.domain.feedback.FeedbackAction;
import com.contentaiops.platform.domain.feedback.FeedbackEvent;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** 反馈、行动与时间线响应。 */
public final class FeedbackResponses {
    private FeedbackResponses() {}

    public record FeedbackView(
            UUID id,
            UUID workspaceId,
            UUID assetId,
            UUID assetVersionId,
            UUID releaseId,
            UUID claimId,
            String scenario,
            String content,
            UUID reporterId,
            String status,
            String resolution,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt,
            OffsetDateTime closedAt,
            long lockVersion) {
        public static FeedbackView from(Feedback feedback) {
            return new FeedbackView(
                    feedback.id(),
                    feedback.workspaceId(),
                    feedback.assetId(),
                    feedback.assetVersionId(),
                    feedback.releaseId(),
                    feedback.claimId(),
                    feedback.scenario(),
                    feedback.content(),
                    feedback.reporterId(),
                    feedback.status().name(),
                    feedback.resolution(),
                    feedback.createdAt(),
                    feedback.updatedAt(),
                    feedback.closedAt(),
                    feedback.lockVersion());
        }
    }

    public record ActionView(
            UUID id,
            String actionType,
            String summary,
            UUID targetAssetId,
            UUID planId,
            UUID requirementId,
            UUID createdBy,
            OffsetDateTime createdAt) {
        public static ActionView from(FeedbackAction action) {
            return new ActionView(
                    action.id(),
                    action.actionType().name(),
                    action.summary(),
                    action.targetAssetId(),
                    action.planId(),
                    action.requirementId(),
                    action.createdBy(),
                    action.createdAt());
        }
    }

    public record EventView(UUID id, String eventType, UUID actorId, String detail, OffsetDateTime createdAt) {
        public static EventView from(FeedbackEvent event) {
            return new EventView(
                    event.id(), event.eventType().name(), event.actorId(), event.detail(), event.createdAt());
        }
    }

    public record Detail(FeedbackView feedback, List<ActionView> actions, List<EventView> events) {
        public static Detail from(FeedbackDetail detail) {
            return new Detail(
                    FeedbackView.from(detail.feedback()),
                    detail.actions().stream().map(ActionView::from).toList(),
                    detail.events().stream().map(EventView::from).toList());
        }
    }
}
