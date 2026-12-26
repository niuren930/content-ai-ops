package com.contentaiops.platform.domain.feedback;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.UUID;

/** 反馈聚合：必须绑定具体版本或使用场景，关闭与不采纳必须留下结论。 */
public record Feedback(
        UUID id,
        UUID workspaceId,
        UUID assetId,
        UUID assetVersionId,
        UUID releaseId,
        UUID claimId,
        String scenario,
        String content,
        UUID reporterId,
        FeedbackStatus status,
        String resolution,
        UUID requestKey,
        OffsetDateTime createdAt,
        UUID updatedBy,
        OffsetDateTime updatedAt,
        OffsetDateTime closedAt,
        long lockVersion) {

    public Feedback {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(assetId, "assetId");
        Objects.requireNonNull(assetVersionId, "assetVersionId");
        scenario = required(scenario, 512, "反馈场景");
        content = required(content, 4000, "反馈内容");
        Objects.requireNonNull(reporterId, "reporterId");
        Objects.requireNonNull(status, "status");
        resolution = resolution == null ? "" : resolution.trim();
        if (resolution.length() > 4000) throw new IllegalArgumentException("反馈结论不能超过 4000 个字符");
        Objects.requireNonNull(requestKey, "requestKey");
        createdAt = utc(createdAt, "创建时间");
        Objects.requireNonNull(updatedBy, "updatedBy");
        updatedAt = utc(updatedAt, "更新时间");
        if (closedAt != null) closedAt = utc(closedAt, "关闭时间");
        if (lockVersion < 0) throw new IllegalArgumentException("反馈锁版本不能为负");
    }

    public static Feedback create(
            UUID workspaceId,
            UUID assetId,
            UUID assetVersionId,
            UUID releaseId,
            UUID claimId,
            String scenario,
            String content,
            UUID reporterId,
            UUID requestKey,
            OffsetDateTime now) {
        return new Feedback(
                UUID.randomUUID(),
                workspaceId,
                assetId,
                assetVersionId,
                releaseId,
                claimId,
                scenario,
                content,
                reporterId,
                FeedbackStatus.OPEN,
                "",
                requestKey,
                now,
                reporterId,
                now,
                null,
                0L);
    }

    public Feedback triage(UUID actorId, String note, OffsetDateTime now) {
        if (status != FeedbackStatus.OPEN) throw new FeedbackStateException("只有待处理反馈可以分流");
        String normalized = required(note, 4000, "分流说明");
        return next(FeedbackStatus.TRIAGED, normalized, actorId, now, null);
    }

    public Feedback actioned(UUID actorId, OffsetDateTime now) {
        if (status != FeedbackStatus.OPEN && status != FeedbackStatus.TRIAGED) {
            throw new FeedbackStateException("只有待处理或已分流反馈可以转行动");
        }
        return next(FeedbackStatus.ACTIONED, resolution, actorId, now, null);
    }

    public Feedback close(UUID actorId, String result, OffsetDateTime now) {
        if (status == FeedbackStatus.CLOSED) return this;
        if (status == FeedbackStatus.REJECTED) throw new FeedbackStateException("不采纳反馈须先重开再关闭");
        return next(FeedbackStatus.CLOSED, required(result, 4000, "关闭结果"), actorId, now, now);
    }

    public Feedback reject(UUID actorId, String reason, OffsetDateTime now) {
        if (status == FeedbackStatus.CLOSED || status == FeedbackStatus.REJECTED) {
            throw new FeedbackStateException("当前反馈状态不能标记为不采纳");
        }
        return next(FeedbackStatus.REJECTED, required(reason, 4000, "不采纳理由"), actorId, now, now);
    }

    public Feedback reopen(UUID actorId, String reason, OffsetDateTime now) {
        if (status != FeedbackStatus.CLOSED && status != FeedbackStatus.REJECTED) {
            throw new FeedbackStateException("只有已关闭或不采纳反馈可以重开");
        }
        required(reason, 4000, "重开理由");
        return next(FeedbackStatus.OPEN, "", actorId, now, null);
    }

    private Feedback next(
            FeedbackStatus nextStatus, String nextResolution, UUID actorId, OffsetDateTime now, OffsetDateTime closed) {
        return new Feedback(
                id,
                workspaceId,
                assetId,
                assetVersionId,
                releaseId,
                claimId,
                scenario,
                content,
                reporterId,
                nextStatus,
                nextResolution,
                requestKey,
                createdAt,
                actorId,
                now,
                closed,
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
