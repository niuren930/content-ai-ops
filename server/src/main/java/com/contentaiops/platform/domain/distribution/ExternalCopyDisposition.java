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

    public ExternalCopyDisposition verify(String resolutionNote, UUID actorId, OffsetDateTime now) {
        if (status == ExternalCopyStatus.VERIFIED) return this;
        String normalized = text(resolutionNote, 2000, "处置说明", true);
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

    private static String text(String value, int max, String label, boolean required) {
        String normalized = value == null ? "" : value.trim();
        if (required && normalized.isEmpty()) throw new IllegalArgumentException(label + "不能为空");
        if (normalized.length() > max) throw new IllegalArgumentException(label + "不能超过 " + max + " 个字符");
        return normalized;
    }
}
