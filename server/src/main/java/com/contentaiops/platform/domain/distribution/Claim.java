package com.contentaiops.platform.domain.distribution;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.UUID;

/** 内容使用者在开放窗口内领取确定版本的记录。 */
public record Claim(
        UUID id,
        UUID workspaceId,
        UUID releaseId,
        UUID releaseRevisionId,
        UUID releaseItemId,
        UUID assetVersionId,
        String audience,
        UUID consumerId,
        ClaimStatus status,
        UUID requestKey,
        OffsetDateTime claimedAt,
        OffsetDateTime invalidatedAt,
        String invalidationReason,
        long lockVersion) {

    public Claim {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(releaseId, "releaseId");
        Objects.requireNonNull(releaseRevisionId, "releaseRevisionId");
        Objects.requireNonNull(releaseItemId, "releaseItemId");
        Objects.requireNonNull(assetVersionId, "assetVersionId");
        audience = required(audience, 160, "领取受众");
        Objects.requireNonNull(consumerId, "consumerId");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(requestKey, "requestKey");
        claimedAt = utc(claimedAt, "领取时间");
        if (invalidatedAt != null) invalidatedAt = utc(invalidatedAt, "失效时间");
        invalidationReason = invalidationReason == null ? "" : invalidationReason.trim();
        if (invalidationReason.length() > 1000) {
            throw new IllegalArgumentException("失效原因不能超过 1000 个字符");
        }
        if (lockVersion < 0) throw new IllegalArgumentException("领取记录锁版本不能为负");
    }

    public static Claim create(
            UUID workspaceId,
            UUID releaseId,
            UUID releaseRevisionId,
            UUID releaseItemId,
            UUID assetVersionId,
            String audience,
            UUID consumerId,
            UUID requestKey,
            OffsetDateTime now) {
        return new Claim(
                UUID.randomUUID(),
                workspaceId,
                releaseId,
                releaseRevisionId,
                releaseItemId,
                assetVersionId,
                audience,
                consumerId,
                ClaimStatus.ACTIVE,
                requestKey,
                now,
                null,
                "",
                0L);
    }

    public Claim invalidate(String reason, OffsetDateTime now) {
        if (status == ClaimStatus.INVALIDATED) return this;
        return new Claim(
                id,
                workspaceId,
                releaseId,
                releaseRevisionId,
                releaseItemId,
                assetVersionId,
                audience,
                consumerId,
                ClaimStatus.INVALIDATED,
                requestKey,
                claimedAt,
                now,
                reason,
                lockVersion + 1);
    }

    private static String required(String value, int max, String label) {
        String normalized = value == null ? "" : value.trim();
        if (normalized.isEmpty() || normalized.length() > max) {
            throw new IllegalArgumentException(label + "不能为空且不能超过 " + max + " 个字符");
        }
        return normalized;
    }

    private static OffsetDateTime utc(OffsetDateTime value, String label) {
        if (value == null) throw new IllegalArgumentException(label + "不能为空");
        return value.withOffsetSameInstant(ZoneOffset.UTC);
    }
}
