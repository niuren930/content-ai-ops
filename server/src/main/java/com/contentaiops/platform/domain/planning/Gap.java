package com.contentaiops.platform.domain.planning;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

/** 持续缺口聚合，管理覆盖缺口、制作预占与发布履行量。 */
public record Gap(
        UUID id,
        UUID workspaceId,
        UUID planId,
        UUID requirementId,
        UUID requirementRevisionId,
        UUID latestRunId,
        String stableKey,
        String audience,
        GapStatus status,
        int episode,
        int missingQuantity,
        int reservedQuantity,
        int fulfilledQuantity,
        OffsetDateTime lastClosedAt,
        OffsetDateTime closedAt,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        long lockVersion) {

    /** 校验缺口基本约束：标识与状态非空，轮次至少为 1，缺口/预占/履行数量均不得为负。 */
    public Gap {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(status, "status");
        if (episode < 1 || missingQuantity < 0 || reservedQuantity < 0 || fulfilledQuantity < 0) {
            throw new IllegalArgumentException("缺口轮次和数量不合法");
        }
    }

    /** 根据覆盖批次创建缺口：无缺口（missingQuantity 为 0）时直接关闭并记录关闭时间，否则以开放状态、首轮（episode=1）开启，预占和履行数量均为 0。 */
    public static Gap createForRun(
            UUID workspaceId,
            UUID planId,
            UUID requirementId,
            UUID requirementRevisionId,
            UUID runId,
            String stableKey,
            String audience,
            int missingQuantity,
            OffsetDateTime now) {
        // 缺口为零视为已满足，初始即关闭
        boolean satisfied = missingQuantity == 0;
        return new Gap(
                UUID.randomUUID(),
                workspaceId,
                planId,
                requirementId,
                requirementRevisionId,
                runId,
                stableKey,
                audience,
                satisfied ? GapStatus.CLOSED : GapStatus.OPEN,
                1,
                missingQuantity,
                0,
                0,
                null,
                satisfied ? now : null,
                now,
                now,
                0L);
    }

    /** 用最新覆盖批次同步缺口：更新需求修订、所属批次与缺口数量，处理关闭/重开轮次递增，并清零本批次履行量、递增锁版本。 */
    public Gap synchronizeRun(UUID revisionId, UUID runId, int nextMissing, String audience, OffsetDateTime now) {
        if (nextMissing < 0) throw new IllegalArgumentException("缺口数量不能为负");
        boolean nextSatisfied = nextMissing == 0;
        GapStatus nextStatus = nextSatisfied ? GapStatus.CLOSED : GapStatus.OPEN;
        int nextEpisode = episode;
        OffsetDateTime nextLastClosedAt = lastClosedAt;
        OffsetDateTime nextClosedAt = closedAt;
        // 已关闭缺口再次出现缺口：开启新一轮 episode，并把原关闭时间归档到上次关闭时间
        if (status == GapStatus.CLOSED && !nextSatisfied) {
            nextEpisode++;
            nextLastClosedAt = closedAt == null ? lastClosedAt : closedAt;
            nextClosedAt = null;
        } else if (status == GapStatus.OPEN && nextSatisfied) {
            // 开放缺口被覆盖补足：记录本次关闭时间
            nextClosedAt = now;
        }
        // 新批次重新计算履行量，履行计数从零开始
        return new Gap(
                id,
                workspaceId,
                planId,
                requirementId,
                revisionId,
                runId,
                stableKey,
                audience,
                nextStatus,
                nextEpisode,
                nextMissing,
                reservedQuantity,
                0,
                nextLastClosedAt,
                nextClosedAt,
                createdAt,
                now,
                lockVersion + 1);
    }

    /** 计算缺口当前可供派单的份额：缺口数量扣减已预占和已履行数量，最低为 0。 */
    public int availableForOrder() {
        return Math.max(0, missingQuantity - reservedQuantity - fulfilledQuantity);
    }

    /** 为制作单预占缺口份额：要求缺口开放且可用份额足够，返回预占数量增加后的新缺口实例。 */
    public Gap reserve(int quantity, OffsetDateTime now) {
        requireOpenAndAvailable(quantity);
        return withQuantities(missingQuantity, reservedQuantity + quantity, fulfilledQuantity, now);
    }

    /** 释放已预占份额（如制作单取消或拒接）：预占数量不足时拒绝，返回预占减少后的新缺口实例。 */
    public Gap release(int quantity, OffsetDateTime now) {
        if (reservedQuantity < quantity) throw new PlanningStateException("制作单预占数量不足，无法释放");
        return withQuantities(missingQuantity, reservedQuantity - quantity, fulfilledQuantity, now);
    }

    /** 将已预占份额转为正式履行（制作单发布）：预占数量不足时拒绝，预占减少、履行增加。 */
    public Gap fulfill(int quantity, OffsetDateTime now) {
        if (reservedQuantity < quantity) throw new PlanningStateException("制作单预占数量不足，无法转履行");
        return withQuantities(missingQuantity, reservedQuantity - quantity, fulfilledQuantity + quantity, now);
    }

    /** 校验缺口处于开放状态且本次派单数量在可派份额范围内（至少 1 且不超过剩余可用量）。 */
    private void requireOpenAndAvailable(int quantity) {
        if (status != GapStatus.OPEN) throw new PlanningStateException("缺口已关闭，不能继续派单");
        if (quantity < 1 || quantity > availableForOrder()) {
            throw new PlanningStateException("制作单数量超过缺口可派份额，请刷新覆盖批次");
        }
    }

    /** 保留缺口标识、状态、轮次和关闭记录，仅替换三类数量并刷新更新时间、递增锁版本。 */
    private Gap withQuantities(int missing, int reserved, int fulfilled, OffsetDateTime now) {
        return new Gap(
                id,
                workspaceId,
                planId,
                requirementId,
                requirementRevisionId,
                latestRunId,
                stableKey,
                audience,
                status,
                episode,
                missing,
                reserved,
                fulfilled,
                lastClosedAt,
                closedAt,
                createdAt,
                now,
                lockVersion + 1);
    }
}
