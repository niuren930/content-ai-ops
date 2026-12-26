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

    public static FeedbackEvent create(
            UUID workspaceId,
            UUID feedbackId,
            UUID actorId,
            FeedbackEventType eventType,
            String detail,
            OffsetDateTime now) {
        return new FeedbackEvent(UUID.randomUUID(), workspaceId, feedbackId, actorId, eventType, detail, now);
    }
}
