package com.contentaiops.platform.application.port.out.planning;

import com.contentaiops.platform.domain.planning.*;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 计划、需求修订、覆盖批次和缺口的持久化端口，所有查询必须限定工作空间。 */
public interface PlanningRepository {
    void lockPlan(UUID workspaceId, UUID planId);

    Optional<PreparationPlan> findPlan(UUID workspaceId, UUID planId);

    Optional<PreparationPlan> findPlanByRequest(UUID workspaceId, UUID actorId, UUID requestKey);

    List<PreparationPlan> listPlans(UUID workspaceId, long offset, int limit);

    void createPlan(PreparationPlan plan);

    void updatePlan(PreparationPlan plan);

    Optional<PlanRequirement> findRequirement(UUID workspaceId, UUID planId, UUID requirementId);

    Optional<PlanRequirement> findRequirementByKey(UUID workspaceId, UUID planId, String stableKey);

    List<RequirementSnapshot> listSnapshots(UUID workspaceId, UUID planId, boolean activeOnly);

    Optional<RequirementSnapshot> findCurrentSnapshot(UUID workspaceId, UUID planId, UUID requirementId);

    void createRequirement(PlanRequirement requirement, RequirementRevision revision);

    void reviseRequirement(PlanRequirement requirement, RequirementRevision revision);

    int activeRequirementCount(UUID workspaceId, UUID planId);

    Optional<CoverageRun> findRun(UUID workspaceId, UUID planId, UUID runId);

    Optional<CoverageRun> findRunByRequest(UUID workspaceId, UUID actorId, UUID requestKey);

    Optional<CoverageRun> latestRun(UUID workspaceId, UUID planId);

    List<CoverageRun> listRuns(UUID workspaceId, UUID planId, long offset, int limit);

    int nextRunNumber(UUID workspaceId, UUID planId);

    void createRun(CoverageRun run, List<CoverageLine> lines);

    List<CoverageLine> listLines(UUID workspaceId, UUID runId);

    Optional<Gap> findGap(UUID workspaceId, UUID gapId);

    Optional<Gap> lockGap(UUID workspaceId, UUID gapId);

    Optional<Gap> findGap(UUID workspaceId, UUID planId, UUID requirementId, String audience);

    List<Gap> listGaps(UUID workspaceId, UUID planId, long offset, int limit);

    /** 查询计划下全部开放缺口，用于关闭已停用或已改为可选的需求缺口。 */
    List<Gap> listOpenGaps(UUID workspaceId, UUID planId);

    Gap createGap(Gap gap);

    Gap updateGap(Gap gap);
}
