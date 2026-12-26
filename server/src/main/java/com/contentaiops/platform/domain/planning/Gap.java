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

    public Gap {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(status, "status");
        if (episode < 1 || missingQuantity < 0 || reservedQuantity < 0 || fulfilledQuantity < 0) {
            throw new IllegalArgumentException("缺口轮次和数量不合法");
        }
    }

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

    public Gap synchronizeRun(UUID revisionId, UUID runId, int nextMissing, String audience, OffsetDateTime now) {
        if (nextMissing < 0) throw new IllegalArgumentException("缺口数量不能为负");
        boolean nextSatisfied = nextMissing == 0;
        GapStatus nextStatus = nextSatisfied ? GapStatus.CLOSED : GapStatus.OPEN;
        int nextEpisode = episode;
        OffsetDateTime nextLastClosedAt = lastClosedAt;
        OffsetDateTime nextClosedAt = closedAt;
        if (status == GapStatus.CLOSED && !nextSatisfied) {
            nextEpisode++;
            nextLastClosedAt = closedAt == null ? lastClosedAt : closedAt;
            nextClosedAt = null;
        } else if (status == GapStatus.OPEN && nextSatisfied) {
            nextClosedAt = now;
        }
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

    public int availableForOrder() {
        return Math.max(0, missingQuantity - reservedQuantity - fulfilledQuantity);
    }

    public Gap reserve(int quantity, OffsetDateTime now) {
        requireOpenAndAvailable(quantity);
        return withQuantities(missingQuantity, reservedQuantity + quantity, fulfilledQuantity, now);
    }

    public Gap release(int quantity, OffsetDateTime now) {
        if (reservedQuantity < quantity) throw new PlanningStateException("制作单预占数量不足，无法释放");
        return withQuantities(missingQuantity, reservedQuantity - quantity, fulfilledQuantity, now);
    }

    public Gap fulfill(int quantity, OffsetDateTime now) {
        if (reservedQuantity < quantity) throw new PlanningStateException("制作单预占数量不足，无法转履行");
        return withQuantities(missingQuantity, reservedQuantity - quantity, fulfilledQuantity + quantity, now);
    }

    private void requireOpenAndAvailable(int quantity) {
        if (status != GapStatus.OPEN) throw new PlanningStateException("缺口已关闭，不能继续派单");
        if (quantity < 1 || quantity > availableForOrder()) {
            throw new PlanningStateException("制作单数量超过缺口可派份额，请刷新覆盖批次");
        }
    }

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
