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

    /** 校验行动说明及不同行动类型所需的关联对象，清理说明文本并将创建时间统一为 UTC。 */
    public FeedbackAction {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(feedbackId, "feedbackId");
        Objects.requireNonNull(actionType, "actionType");
        summary = summary == null ? "" : summary.trim();
        if (summary.isEmpty() || summary.length() > 2000) {
            throw new IllegalArgumentException("反馈行动说明不能为空且不能超过 2000 个字符");
        }
        // 修订行动必须指向目标资产，且不得关联下一轮计划
        if (actionType == FeedbackActionType.REVISION && targetAssetId == null) {
            throw new IllegalArgumentException("修订行动必须指定目标资产");
        }
        if (actionType == FeedbackActionType.REVISION && planId != null) {
            throw new IllegalArgumentException("修订行动不能指定下一轮计划");
        }
        // 下一轮需求行动必须同时关联计划和已创建需求
        if (actionType == FeedbackActionType.NEXT_ROUND && (planId == null || requirementId == null)) {
            throw new IllegalArgumentException("下一轮需求行动必须关联计划和已创建需求");
        }
        Objects.requireNonNull(createdBy, "createdBy");
        if (createdAt == null) throw new IllegalArgumentException("行动创建时间不能为空");
        createdAt = createdAt.withOffsetSameInstant(ZoneOffset.UTC);
    }

    /** 登记一条反馈转出的行动记录，并绑定反馈、行动类型、目标资产或计划需求与创建人。 */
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
