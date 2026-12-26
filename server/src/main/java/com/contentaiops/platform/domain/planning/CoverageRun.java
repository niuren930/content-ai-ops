package com.contentaiops.platform.domain.planning;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** 不可变覆盖计算批次，冻结计划快照、规则版本、数据水位和汇总。 */
public record CoverageRun(
        UUID id,
        UUID workspaceId,
        UUID planId,
        int planRevisionNo,
        int runNumber,
        String rulesVersion,
        OffsetDateTime asOf,
        Map<String, Object> inputWatermark,
        String channelReadinessStatus,
        CoverageSummary summary,
        PreparationPlan planSnapshot,
        UUID requestKey,
        CoverageRunStatus status,
        UUID createdBy,
        OffsetDateTime createdAt) {

    public CoverageRun {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(planId, "planId");
        if (planRevisionNo < 1 || runNumber < 1) throw new IllegalArgumentException("批次修订号和序号必须大于零");
        rulesVersion = Objects.requireNonNull(rulesVersion, "rulesVersion");
        asOf = Objects.requireNonNull(asOf, "asOf").withOffsetSameInstant(ZoneOffset.UTC);
        inputWatermark = inputWatermark == null ? Map.of() : Map.copyOf(inputWatermark);
        channelReadinessStatus = Objects.requireNonNull(channelReadinessStatus, "channelReadinessStatus");
        Objects.requireNonNull(summary, "summary");
        Objects.requireNonNull(planSnapshot, "planSnapshot");
        Objects.requireNonNull(requestKey, "requestKey");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdBy, "createdBy");
        createdAt = Objects.requireNonNull(createdAt, "createdAt").withOffsetSameInstant(ZoneOffset.UTC);
    }

    public static CoverageRun completed(
            UUID workspaceId,
            PreparationPlan plan,
            int runNumber,
            String rulesVersion,
            OffsetDateTime asOf,
            Map<String, Object> inputWatermark,
            CoverageSummary summary,
            UUID requestKey,
            UUID actorId) {
        return completed(
                workspaceId,
                plan,
                runNumber,
                rulesVersion,
                asOf,
                inputWatermark,
                summary,
                "NOT_CONNECTED",
                requestKey,
                actorId);
    }

    public static CoverageRun completed(
            UUID workspaceId,
            PreparationPlan plan,
            int runNumber,
            String rulesVersion,
            OffsetDateTime asOf,
            Map<String, Object> inputWatermark,
            CoverageSummary summary,
            String channelReadinessStatus,
            UUID requestKey,
            UUID actorId) {
        return new CoverageRun(
                UUID.randomUUID(),
                workspaceId,
                plan.id(),
                plan.revisionNo(),
                runNumber,
                rulesVersion,
                asOf,
                inputWatermark,
                channelReadinessStatus,
                summary,
                plan,
                requestKey,
                CoverageRunStatus.COMPLETED,
                actorId,
                asOf);
    }
}
