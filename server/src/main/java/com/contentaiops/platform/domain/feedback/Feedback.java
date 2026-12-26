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

    /** 校验反馈必填标识、场景与内容长度、结论长度，归一化 UTC 时间并确保锁版本非负。 */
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

    /** 创建待处理反馈，初始状态为 {@link FeedbackStatus#OPEN}、锁版本为 0，创建人与更新人均为反馈人。 */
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

    /**
     * 登记分流说明并将待处理反馈置为已分流，分流说明写入当前结论。
     *
     * @throws FeedbackStateException 当前状态不是待处理
     */
    public Feedback triage(UUID actorId, String note, OffsetDateTime now) {
        // 仅待处理反馈可分流入已分流状态
        if (status != FeedbackStatus.OPEN) throw new FeedbackStateException("只有待处理反馈可以分流");
        String normalized = required(note, 4000, "分流说明");
        // 写入分流说明作为当前处理结论，清空关闭时间
        return next(FeedbackStatus.TRIAGED, normalized, actorId, now, null);
    }

    /**
     * 将待处理或已分流反馈转为已转行动状态，并保留已有处理结论。
     *
     * @throws FeedbackStateException 当前状态不是待处理或已分流
     */
    public Feedback actioned(UUID actorId, OffsetDateTime now) {
        // 已关闭、不采纳或已转行动的反馈不能再次转行动
        if (status != FeedbackStatus.OPEN && status != FeedbackStatus.TRIAGED) {
            throw new FeedbackStateException("只有待处理或已分流反馈可以转行动");
        }
        // 流转时沿用当前结论，不改变关闭时间
        return next(FeedbackStatus.ACTIONED, resolution, actorId, now, null);
    }

    /**
     * 关闭反馈并记录关闭结果；已关闭反馈幂等返回自身，不采纳反馈须先重开才能关闭。
     *
     * @throws FeedbackStateException 当前状态为不采纳
     */
    public Feedback close(UUID actorId, String result, OffsetDateTime now) {
        // 已关闭记录直接幂等返回，不刷新关闭时间与锁版本
        if (status == FeedbackStatus.CLOSED) return this;
        // 不采纳不是可关闭状态，必须重开后才能关闭
        if (status == FeedbackStatus.REJECTED) throw new FeedbackStateException("不采纳反馈须先重开再关闭");
        // 关闭结果必填，同时写入关闭时间
        return next(FeedbackStatus.CLOSED, required(result, 4000, "关闭结果"), actorId, now, now);
    }

    /**
     * 将反馈标记为不采纳，并记录不采纳理由与关闭时间。
     *
     * @throws FeedbackStateException 当前状态为已关闭或不采纳
     */
    public Feedback reject(UUID actorId, String reason, OffsetDateTime now) {
        // 已关闭或不采纳的反馈不能再次标记为不采纳
        if (status == FeedbackStatus.CLOSED || status == FeedbackStatus.REJECTED) {
            throw new FeedbackStateException("当前反馈状态不能标记为不采纳");
        }
        // 不采纳理由必填，同时写入关闭时间
        return next(FeedbackStatus.REJECTED, required(reason, 4000, "不采纳理由"), actorId, now, now);
    }

    /**
     * 将已关闭或不采纳的反馈重开为待处理状态，重置结论与关闭时间。
     * 重开必须提供理由。
     *
     * @throws FeedbackStateException 当前状态不是已关闭或不采纳
     */
    public Feedback reopen(UUID actorId, String reason, OffsetDateTime now) {
        // 仅已关闭或不采纳这两个终态允许重开
        if (status != FeedbackStatus.CLOSED && status != FeedbackStatus.REJECTED) {
            throw new FeedbackStateException("只有已关闭或不采纳反馈可以重开");
        }
        // 校验重开理由必填，但重开后不保留原结论
        required(reason, 4000, "重开理由");
        // 回到待处理并清空原结论与关闭时间
        return next(FeedbackStatus.OPEN, "", actorId, now, null);
    }

    /** 不可变复制反馈并应用目标状态与结论，记录更新人和更新时间，按需写入关闭时间并递增锁版本。 */
    private Feedback next(
            FeedbackStatus nextStatus, String nextResolution, UUID actorId, OffsetDateTime now, OffsetDateTime closed) {
        // 仅替换状态、结论、更新与关闭字段，反馈内容、版本引用和创建信息保持不变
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
