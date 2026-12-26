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

    /** 规范化并校验覆盖批次：校验修订号和批次序号、冻结计划快照、规则版本、数据水位及汇总，时间统一为 UTC。 */
    public CoverageRun {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(planId, "planId");
        if (planRevisionNo < 1 || runNumber < 1) throw new IllegalArgumentException("批次修订号和序号必须大于零");
        rulesVersion = Objects.requireNonNull(rulesVersion, "rulesVersion");
        asOf = Objects.requireNonNull(asOf, "asOf").withOffsetSameInstant(ZoneOffset.UTC);
        // 数据水位可为空，非空时复制为不可变映射
        inputWatermark = inputWatermark == null ? Map.of() : Map.copyOf(inputWatermark);
        channelReadinessStatus = Objects.requireNonNull(channelReadinessStatus, "channelReadinessStatus");
        Objects.requireNonNull(summary, "summary");
        Objects.requireNonNull(planSnapshot, "planSnapshot");
        Objects.requireNonNull(requestKey, "requestKey");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdBy, "createdBy");
        createdAt = Objects.requireNonNull(createdAt, "createdAt").withOffsetSameInstant(ZoneOffset.UTC);
    }

    /** 创建已完成批次（未接入渠道回执，渠道就绪状态固定为 NOT_CONNECTED）。 */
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

    /** 创建指定渠道回执就绪状态的已完成批次：冻结计划修订号与快照，批次时间取计算基准时刻 asOf，初始状态为已完成。 */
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
        // 批次绑定计划当前修订号并冻结整个计划快照，便于后续回溯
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
