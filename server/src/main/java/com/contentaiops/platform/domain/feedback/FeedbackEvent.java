package com.contentaiops.platform.domain.feedback;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.UUID;

/** 反馈处理时间线中的追加事件。 */
public record FeedbackEvent(
        UUID id,
        UUID workspaceId,
        UUID feedbackId,
        UUID actorId,
        FeedbackEventType eventType,
        String detail,
        OffsetDateTime createdAt) {

    /** 校验必填标识与事件类型，清理事件说明并限制长度，将事件时间统一为 UTC。 */
    public FeedbackEvent {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(feedbackId, "feedbackId");
        Objects.requireNonNull(actorId, "actorId");
        Objects.requireNonNull(eventType, "eventType");
        detail = detail == null ? "" : detail.trim();
        if (detail.isEmpty() || detail.length() > 2000) {
            throw new IllegalArgumentException("反馈事件说明不能为空且不能超过 2000 个字符");
        }
        if (createdAt == null) throw new IllegalArgumentException("反馈事件时间不能为空");
        createdAt = createdAt.withOffsetSameInstant(ZoneOffset.UTC);
    }

    /** 追加一条反馈时间线事件，记录操作人、事件类型、说明与发生时刻。 */
    public static FeedbackEvent create(
            UUID workspaceId,
            UUID feedbackId,
            UUID actorId,
            FeedbackEventType eventType,
            String detail,
            OffsetDateTime now) {
        // 时间线只追加事件轨迹，不修改反馈主记录
        return new FeedbackEvent(UUID.randomUUID(), workspaceId, feedbackId, actorId, eventType, detail, now);
    }
}
