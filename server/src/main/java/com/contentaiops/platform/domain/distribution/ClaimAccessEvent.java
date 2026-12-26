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

    /** 校验必填标识与事件类型，清理事件说明默认值和长度，并将发生时间统一为 UTC。 */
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

    /**
     * 追加一条领取查看、下载或确认使用的访问证据，记录操作人、事件类型、关联文件、说明与发生时刻。
     */
    public static ClaimAccessEvent create(
            UUID workspaceId,
            UUID claimId,
            UUID actorId,
            ClaimEventType eventType,
            UUID fileId,
            String detail,
            OffsetDateTime now) {
        // 访问事件按发生时刻追加，不修改原领取记录
        return new ClaimAccessEvent(UUID.randomUUID(), workspaceId, claimId, actorId, eventType, fileId, detail, now);
    }

    /** 校验事件时间非空并转换为 UTC 偏移。 */
    private static OffsetDateTime utc(OffsetDateTime value) {
        if (value == null) throw new IllegalArgumentException("领取事件时间不能为空");
        return value.withOffsetSameInstant(ZoneOffset.UTC);
    }
}
