package com.contentaiops.platform.domain.distribution;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.UUID;

/** 领取查看、下载和确认使用的追加证据。 */
public record ClaimAccessEvent(
        UUID id,
        UUID workspaceId,
        UUID claimId,
        UUID actorId,
        ClaimEventType eventType,
        UUID fileId,
        String detail,
        OffsetDateTime occurredAt) {

    public ClaimAccessEvent {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(claimId, "claimId");
        Objects.requireNonNull(actorId, "actorId");
        Objects.requireNonNull(eventType, "eventType");
        detail = detail == null ? "" : detail.trim();
        if (detail.length() > 1000) throw new IllegalArgumentException("领取事件说明不能超过 1000 个字符");
        occurredAt = utc(occurredAt);
    }

    public static ClaimAccessEvent create(
            UUID workspaceId,
            UUID claimId,
            UUID actorId,
            ClaimEventType eventType,
            UUID fileId,
            String detail,
            OffsetDateTime now) {
        return new ClaimAccessEvent(UUID.randomUUID(), workspaceId, claimId, actorId, eventType, fileId, detail, now);
    }

    private static OffsetDateTime utc(OffsetDateTime value) {
        if (value == null) throw new IllegalArgumentException("领取事件时间不能为空");
        return value.withOffsetSameInstant(ZoneOffset.UTC);
    }
}
