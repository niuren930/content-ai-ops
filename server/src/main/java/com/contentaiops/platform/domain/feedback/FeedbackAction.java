package com.contentaiops.platform.domain.feedback;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.UUID;

/** 反馈转出的修订、下一轮需求或不处理行动。 */
public record FeedbackAction(
        UUID id,
        UUID workspaceId,
        UUID feedbackId,
        FeedbackActionType actionType,
        String summary,
        UUID targetAssetId,
        UUID planId,
        UUID requirementId,
        UUID createdBy,
        OffsetDateTime createdAt) {

    public FeedbackAction {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(feedbackId, "feedbackId");
        Objects.requireNonNull(actionType, "actionType");
        summary = summary == null ? "" : summary.trim();
        if (summary.isEmpty() || summary.length() > 2000) {
            throw new IllegalArgumentException("反馈行动说明不能为空且不能超过 2000 个字符");
        }
        if (actionType == FeedbackActionType.REVISION && targetAssetId == null) {
            throw new IllegalArgumentException("修订行动必须指定目标资产");
        }
        if (actionType == FeedbackActionType.REVISION && planId != null) {
            throw new IllegalArgumentException("修订行动不能指定下一轮计划");
        }
        if (actionType == FeedbackActionType.NEXT_ROUND && (planId == null || requirementId == null)) {
            throw new IllegalArgumentException("下一轮需求行动必须关联计划和已创建需求");
        }
        Objects.requireNonNull(createdBy, "createdBy");
        if (createdAt == null) throw new IllegalArgumentException("行动创建时间不能为空");
        createdAt = createdAt.withOffsetSameInstant(ZoneOffset.UTC);
    }

    public static FeedbackAction create(
            UUID workspaceId,
            UUID feedbackId,
            FeedbackActionType actionType,
            String summary,
            UUID targetAssetId,
            UUID planId,
            UUID requirementId,
            UUID actorId,
            OffsetDateTime now) {
        return new FeedbackAction(
                UUID.randomUUID(),
                workspaceId,
                feedbackId,
                actionType,
                summary,
                targetAssetId,
                planId,
                requirementId,
                actorId,
                now);
    }
}
