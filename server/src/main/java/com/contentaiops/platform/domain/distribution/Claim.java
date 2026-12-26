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

    /** 校验必填标识、受众和状态，清理失效原因默认值与长度，将时间统一为 UTC 并确保锁版本非负。 */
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

    /** 创建一条有效领取记录，初始状态为 {@link ClaimStatus#ACTIVE}，锁版本为 0，失效信息为空。 */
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

    /**
     * 因版本或发布清单撤回使领取永久失效；已失效记录幂等返回自身。
     * 首次失效时记录失效时间和原因，并将锁版本加一。
     */
    public Claim invalidate(String reason, OffsetDateTime now) {
        // 已失效记录不改写失效时间与原因，直接幂等返回
        if (status == ClaimStatus.INVALIDATED) return this;
        // 写入失效状态、失效时间与原因，并递增锁版本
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

    /** 去除文本首尾空白，并校验其非空且不超过最大长度。 */
    private static String required(String value, int max, String label) {
        String normalized = value == null ? "" : value.trim();
        if (normalized.isEmpty() || normalized.length() > max) {
            throw new IllegalArgumentException(label + "不能为空且不能超过 " + max + " 个字符");
        }
        return normalized;
    }

    /** 校验时间非空并转换为 UTC 偏移。 */
    private static OffsetDateTime utc(OffsetDateTime value, String label) {
        if (value == null) throw new IllegalArgumentException(label + "不能为空");
        return value.withOffsetSameInstant(ZoneOffset.UTC);
    }
}
