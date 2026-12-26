package com.contentaiops.platform.domain.distribution;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.UUID;

/** 人工渠道回执：固定目标身份、入口、版本、证据和核验结论。 */
public record ChannelReceipt(
        UUID id,
        UUID workspaceId,
        UUID releaseId,
        UUID releaseRevisionId,
        UUID releaseItemId,
        UUID assetVersionId,
        String targetIdentity,
        String entryUrl,
        String evidence,
        ReceiptStatus status,
        UUID verifierId,
        OffsetDateTime verifiedAt,
        String note,
        UUID requestKey,
        OffsetDateTime createdAt) {

    /** 校验回执标识、目标身份、证据与核验人，限制可选文本长度并将核验和创建时间统一为 UTC。 */
    public ChannelReceipt {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(releaseId, "releaseId");
        Objects.requireNonNull(releaseRevisionId, "releaseRevisionId");
        Objects.requireNonNull(releaseItemId, "releaseItemId");
        Objects.requireNonNull(assetVersionId, "assetVersionId");
        targetIdentity = required(targetIdentity, 512, "目标身份");
        entryUrl = optional(entryUrl, 2000, "渠道入口");
        evidence = required(evidence, 2000, "回执证据");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(verifierId, "verifierId");
        verifiedAt = utc(verifiedAt, "核验时间");
        note = optional(note, 2000, "回执说明");
        Objects.requireNonNull(requestKey, "requestKey");
        createdAt = utc(createdAt, "创建时间");
    }

    /** 创建一条渠道回执并固定核验结论、核验人与证据；核验时间与创建时间均取传入的当前时刻。 */
    public static ChannelReceipt create(
            UUID workspaceId,
            UUID releaseId,
            UUID releaseRevisionId,
            UUID releaseItemId,
            UUID assetVersionId,
            String targetIdentity,
            String entryUrl,
            String evidence,
            ReceiptStatus status,
            UUID verifierId,
            String note,
            UUID requestKey,
            OffsetDateTime now) {
        // 回执登记即固定核验结论，核验时间与创建时间相同
        return new ChannelReceipt(
                UUID.randomUUID(),
                workspaceId,
                releaseId,
                releaseRevisionId,
                releaseItemId,
                assetVersionId,
                targetIdentity,
                entryUrl,
                evidence,
                status,
                verifierId,
                now,
                note,
                requestKey,
                now);
    }

    /** 校验必填文本：规范化后不能为空且不超过最大长度。 */
    private static String required(String value, int max, String label) {
        String normalized = optional(value, max, label);
        if (normalized.isEmpty()) throw new IllegalArgumentException(label + "不能为空");
        return normalized;
    }

    /** 规范化可选文本：空值转为空串，去除首尾空白并限制最大长度。 */
    private static String optional(String value, int max, String label) {
        String normalized = value == null ? "" : value.trim();
        if (normalized.length() > max) throw new IllegalArgumentException(label + "不能超过 " + max + " 个字符");
        return normalized;
    }

    /** 校验时间非空并转换为 UTC 偏移。 */
    private static OffsetDateTime utc(OffsetDateTime value, String label) {
        if (value == null) throw new IllegalArgumentException(label + "不能为空");
        return value.withOffsetSameInstant(ZoneOffset.UTC);
    }
}
