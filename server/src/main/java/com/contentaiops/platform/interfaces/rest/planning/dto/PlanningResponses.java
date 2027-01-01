package com.contentaiops.platform.interfaces.rest.planning.dto;

import com.contentaiops.platform.application.planning.CoverageView;
import com.contentaiops.platform.domain.planning.*;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 计划与覆盖接口响应模型。 */
public final class PlanningResponses {
    /** 工具类私有构造器，禁止实例化。 */
    private PlanningResponses() {}

    /** 内容准备计划。 */
    public record Plan(
            UUID id,
            UUID workspaceId,
            String title,
            String purpose,
            String audience,
            String channel,
            String region,
            String timezone,
            OffsetDateTime useFrom,
            OffsetDateTime useUntil,
            OffsetDateTime preparationDeadline,
            UUID ownerId,
            PlanStatus status,
            int revisionNo,
            UUID createdBy,
            OffsetDateTime createdAt,
            UUID updatedBy,
            OffsetDateTime updatedAt,
            long lockVersion) {
        /** 将计划领域对象映射为接口响应模型。 */
        public static Plan from(PreparationPlan plan) {
            return new Plan(
                    plan.id(),
                    plan.workspaceId(),
                    plan.title(),
                    plan.purpose(),
                    plan.audience(),
                    plan.channel(),
                    plan.region(),
                    plan.timezone(),
                    plan.useFrom(),
                    plan.useUntil(),
                    plan.preparationDeadline(),
                    plan.ownerId(),
                    plan.status(),
                    plan.revisionNo(),
                    plan.createdBy(),
                    plan.createdAt(),
                    plan.updatedBy(),
                    plan.updatedAt(),
                    plan.lockVersion());
        }
    }

    /** 当前需求身份与当前不可变修订快照。 */
    public record Requirement(
            UUID requirementId,
            UUID workspaceId,
            UUID planId,
            String stableKey,
            RequirementStatus status,
            UUID revisionId,
            int revisionNo,
            String title,
            String typeCode,
            /** 当前修订的业务匹配条件。 */
            Map<String, String> matchFields,
            /** 当前修订是否禁止跨需求复用。 */
            boolean exclusive,
            /** 当前需求修订冻结的字段与检查项。 */
            com.contentaiops.platform.domain.asset.ContentTypeRule typeRule,
            int quantity,
            boolean required,
            OffsetDateTime deadlineAt,
            List<String> acceptanceItems,
            String changeReason,
            UUID revisionCreatedBy,
            OffsetDateTime revisionCreatedAt,
            OffsetDateTime updatedAt,
            long lockVersion) {
        /** 将需求身份与当前修订快照映射为接口响应模型。 */
        public static Requirement from(RequirementSnapshot snapshot) {
            PlanRequirement requirement = snapshot.requirement();
            RequirementRevision revision = snapshot.revision();
            return new Requirement(
                    requirement.id(),
                    requirement.workspaceId(),
                    requirement.planId(),
                    requirement.stableKey(),
                    requirement.status(),
                    revision.id(),
                    revision.revisionNo(),
                    revision.title(),
                    revision.typeCode(),
                    revision.matchFields(),
                    revision.exclusive(),
                    revision.typeRule(),
                    revision.quantity(),
                    revision.required(),
                    revision.deadlineAt(),
                    revision.acceptanceItems(),
                    revision.changeReason(),
                    revision.createdBy(),
                    revision.createdAt(),
                    requirement.updatedAt(),
                    requirement.lockVersion());
        }
    }

    /** 覆盖汇总。 */
    public record Summary(
            int requirementCount,
            int requiredRequirementCount,
            int requiredQuantity,
            int eligibleQuantity,
            int readyQuantity,
            int missingQuantity,
            int pendingListingQuantity,
            boolean fullyCovered,
            String emptyReason) {
        /** 将覆盖汇总领域对象映射为响应模型。 */
        public static Summary from(CoverageSummary value) {
            return new Summary(
                    value.requirementCount(),
                    value.requiredRequirementCount(),
                    value.requiredQuantity(),
                    value.eligibleQuantity(),
                    value.readyQuantity(),
                    value.missingQuantity(),
                    value.pendingListingQuantity(),
                    value.fullyCovered(),
                    value.emptyReason());
        }
    }

    /** 排除原因聚合。 */
    public record Exclusion(CoverageReason reason, int count) {
        /** 将排除原因聚合映射为响应模型。 */
        public static Exclusion from(CoverageExclusion value) {
            return new Exclusion(value.reason(), value.count());
        }
    }

    /** 覆盖批次。 */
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
            Summary summary,
            CoverageRunStatus status,
            UUID createdBy,
            OffsetDateTime createdAt) {
        /** 将覆盖批次领域对象映射为响应模型。 */
        public static CoverageRun from(com.contentaiops.platform.domain.planning.CoverageRun run) {
            return new CoverageRun(
                    run.id(),
                    run.workspaceId(),
                    run.planId(),
                    run.planRevisionNo(),
                    run.runNumber(),
                    run.rulesVersion(),
                    run.asOf(),
                    run.inputWatermark(),
                    run.channelReadinessStatus(),
                    Summary.from(run.summary()),
                    run.status(),
                    run.createdBy(),
                    run.createdAt());
        }
    }

    /** 单需求覆盖结果行。 */
    public record CoverageLine(
            UUID id,
            UUID requirementId,
            UUID requirementRevisionId,
            String stableKey,
            String title,
            String typeCode,
            boolean required,
            OffsetDateTime deadlineAt,
            int requiredQuantity,
            int eligibleQuantity,
            int readyQuantity,
            int missingQuantity,
            int pendingListingQuantity,
            List<Exclusion> exclusions,
            List<UUID> selectedVersionIds,
            List<UUID> selectedAssetIds) {
        /** 将单需求覆盖结果行映射为响应模型。 */
        public static CoverageLine from(com.contentaiops.platform.domain.planning.CoverageLine line) {
            return new CoverageLine(
                    line.id(),
                    line.requirementId(),
                    line.requirementRevisionId(),
                    line.stableKey(),
                    line.title(),
                    line.typeCode(),
                    line.required(),
                    line.deadlineAt(),
                    line.requiredQuantity(),
                    line.eligibleQuantity(),
                    line.readyQuantity(),
                    line.missingQuantity(),
                    line.pendingListingQuantity(),
                    line.exclusions().stream().map(Exclusion::from).toList(),
                    line.selectedVersionIds(),
                    line.selectedAssetIds());
        }
    }

    /** 持续缺口。 */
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
            int availableQuantity,
            OffsetDateTime lastClosedAt,
            OffsetDateTime closedAt,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt,
            long lockVersion) {
        /** 将缺口领域对象映射为响应模型，可派数量取自缺口可派份额。 */
        public static Gap from(com.contentaiops.platform.domain.planning.Gap gap) {
            return new Gap(
                    gap.id(),
                    gap.workspaceId(),
                    gap.planId(),
                    gap.requirementId(),
                    gap.requirementRevisionId(),
                    gap.latestRunId(),
                    gap.stableKey(),
                    gap.audience(),
                    gap.status(),
                    gap.episode(),
                    gap.missingQuantity(),
                    gap.reservedQuantity(),
                    gap.fulfilledQuantity(),
                    gap.availableForOrder(),
                    gap.lastClosedAt(),
                    gap.closedAt(),
                    gap.createdAt(),
                    gap.updatedAt(),
                    gap.lockVersion());
        }
    }

    /** 最近覆盖批次、需求行和持续缺口。 */
    public record CoverageView(
            Plan plan,
            CoverageRun run,
            List<CoverageLine> lines,
            List<Gap> gaps,
            boolean stale,
            List<DeadlineSnapshot> deadlines,
            /** 本批准备和独立的历史按期指标。 */
            ReadinessMetrics metrics) {
        /** 将应用层覆盖视图映射为接口响应模型。 */
        public static CoverageView from(com.contentaiops.platform.application.planning.CoverageView value) {
            return new CoverageView(
                    Plan.from(value.plan()),
                    value.run() == null ? null : CoverageRun.from(value.run()),
                    value.lines().stream().map(CoverageLine::from).toList(),
                    value.gaps().stream().map(Gap::from).toList(),
                    value.stale(),
                    value.deadlines(),
                    value.metrics());
        }
    }
}
