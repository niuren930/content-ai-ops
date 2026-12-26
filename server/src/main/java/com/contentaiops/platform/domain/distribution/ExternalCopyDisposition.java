package com.contentaiops.platform.domain.distribution;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.UUID;

/** 发布撤回后已知外部副本的处置记录。 */
public record ExternalCopyDisposition(
        UUID id,
        UUID workspaceId,
        UUID releaseId,
        UUID releaseItemId,
        UUID assetVersionId,
        String targetIdentity,
        String entryUrl,
        ExternalCopyStatus status,
        String note,
        UUID recordedBy,
        OffsetDateTime recordedAt,
        UUID resolvedBy,
        OffsetDateTime resolvedAt,
        long lockVersion) {

    /** 校验必填标识、目标身份与渠道入口，规范化文本与 UTC 时间并确保锁版本非负。 */
    public ExternalCopyDisposition {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(releaseId, "releaseId");
        Objects.requireNonNull(releaseItemId, "releaseItemId");
        Objects.requireNonNull(assetVersionId, "assetVersionId");
        targetIdentity = text(targetIdentity, 512, "目标身份", true);
        entryUrl = text(entryUrl, 2000, "渠道入口", false);
        Objects.requireNonNull(status, "status");
        note = text(note, 2000, "处置说明", false);
        Objects.requireNonNull(recordedBy, "recordedBy");
        if (recordedAt == null) throw new IllegalArgumentException("登记时间不能为空");
        recordedAt = recordedAt.withOffsetSameInstant(ZoneOffset.UTC);
        if (resolvedAt != null) resolvedAt = resolvedAt.withOffsetSameInstant(ZoneOffset.UTC);
        if (lockVersion < 0) throw new IllegalArgumentException("副本处置锁版本不能为负");
    }

    /**
     * 登记一个待处置的外部副本，初始状态为 {@link ExternalCopyStatus#PENDING_DISPOSITION}，
     * 尚无处置结果、解决人与解决时间，锁版本为 0。
     */
    public static ExternalCopyDisposition pending(
            UUID workspaceId,
            UUID releaseId,
            UUID releaseItemId,
            UUID assetVersionId,
            String targetIdentity,
            String entryUrl,
            UUID actorId,
            OffsetDateTime now) {
        return new ExternalCopyDisposition(
                UUID.randomUUID(),
                workspaceId,
                releaseId,
                releaseItemId,
                assetVersionId,
                targetIdentity,
                entryUrl,
                ExternalCopyStatus.PENDING_DISPOSITION,
                "",
                actorId,
                now,
                null,
                null,
                0L);
    }

    /**
     * 核实时已登记的外部副本完成停用、收回或替换；已核实记录幂等返回自身。
     * 核实时必须填写处置说明，并记录解决人、解决时间，同时将锁版本加一。
     */
    public ExternalCopyDisposition verify(String resolutionNote, UUID actorId, OffsetDateTime now) {
        // 已核实的副本保持原处置说明与解决信息，直接幂等返回
        if (status == ExternalCopyStatus.VERIFIED) return this;
        // 处置说明必填，用于记录外部副本清理或停用依据
        String normalized = text(resolutionNote, 2000, "处置说明", true);
        // 状态置为已核实，写入处置说明、解决人、解决时间并递增锁版本
        return new ExternalCopyDisposition(
                id,
                workspaceId,
                releaseId,
                releaseItemId,
                assetVersionId,
                targetIdentity,
                entryUrl,
                ExternalCopyStatus.VERIFIED,
                normalized,
                recordedBy,
                recordedAt,
                actorId,
                now,
                lockVersion + 1);
    }

    /** 去除文本首尾空白，按必填标记校验非空并限制最大长度。 */
    private static String text(String value, int max, String label, boolean required) {
        String normalized = value == null ? "" : value.trim();
        if (required && normalized.isEmpty()) throw new IllegalArgumentException(label + "不能为空");
        if (normalized.length() > max) throw new IllegalArgumentException(label + "不能超过 " + max + " 个字符");
        return normalized;
    }
}
