package com.contentaiops.platform.application.port.out.planning;

import com.contentaiops.platform.domain.planning.*;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 计划、需求修订、覆盖批次和缺口的持久化端口，所有查询必须限定工作空间。 */
public interface PlanningRepository {
    /** 当前空间覆盖输入水位；任意资格变更均递增。 */
    long inputEpoch(UUID workspaceId);

    /** 首次启用冻结基线，后续调用只登记新增必需项并标记为基线后新增。 */
    void registerDeadlines(UUID workspaceId, UUID planId, boolean afterBaseline);

    /** 在资格锁内完成到期留档，仅能将未冻结项写入一次。 */
    void freezeDeadlines(UUID workspaceId, UUID planId);

    /** 查询计划的截止留档，按截止时刻和稳定键排序。 */
    List<DeadlineSnapshot> deadlines(UUID workspaceId, UUID planId);

    /** 查询存在到期未冻结需求的计划，供定时任务分批处理。 */
    List<PreparationPlan> dueDeadlinePlans();

    /** 对计划加行级锁，串行化同一计划下的需求与覆盖变更。 */
    void lockPlan(UUID workspaceId, UUID planId);

    /** 按工作空间与计划标识查询计划。 */
    Optional<PreparationPlan> findPlan(UUID workspaceId, UUID planId);

    /** 按创建人与幂等键查询已创建的计划。 */
    Optional<PreparationPlan> findPlanByRequest(UUID workspaceId, UUID actorId, UUID requestKey);

    /** 分页列出工作空间下的计划，offset 为跳过条数，limit 为最大返回条数。 */
    List<PreparationPlan> listPlans(UUID workspaceId, long offset, int limit);

    /** 保存新建计划。 */
    void createPlan(PreparationPlan plan);

    /** 更新计划配置及乐观锁版本。 */
    void updatePlan(PreparationPlan plan);

    /** 按标识查询计划需求身份（不含修订内容）。 */
    Optional<PlanRequirement> findRequirement(UUID workspaceId, UUID planId, UUID requirementId);

    /** 按计划内稳定键查询需求，用于幂等创建校验。 */
    Optional<PlanRequirement> findRequirementByKey(UUID workspaceId, UUID planId, String stableKey);

    /** 列出计划下全部需求快照；activeOnly 为真时仅返回有效需求。 */
    List<RequirementSnapshot> listSnapshots(UUID workspaceId, UUID planId, boolean activeOnly);

    /** 查询单条需求的当前修订快照。 */
    Optional<RequirementSnapshot> findCurrentSnapshot(UUID workspaceId, UUID planId, UUID requirementId);

    /** 持久化新需求身份及其首版不可变修订。 */
    void createRequirement(PlanRequirement requirement, RequirementRevision revision);

    /** 更新需求状态并追加新的不可变修订。 */
    void reviseRequirement(PlanRequirement requirement, RequirementRevision revision);

    /** 统计计划下状态为 ACTIVE 的有效需求数量。 */
    int activeRequirementCount(UUID workspaceId, UUID planId);

    /** 查询指定覆盖批次。 */
    Optional<CoverageRun> findRun(UUID workspaceId, UUID planId, UUID runId);

    /** 按操作人与幂等键查询覆盖批次。 */
    Optional<CoverageRun> findRunByRequest(UUID workspaceId, UUID actorId, UUID requestKey);

    /** 查询计划最近一次覆盖批次。 */
    Optional<CoverageRun> latestRun(UUID workspaceId, UUID planId);

    /** 分页列出计划的覆盖批次，offset 为跳过条数，limit 为最大返回条数。 */
    List<CoverageRun> listRuns(UUID workspaceId, UUID planId, long offset, int limit);

    /** 生成计划内下一个覆盖批次序号。 */
    int nextRunNumber(UUID workspaceId, UUID planId);

    /** 保存覆盖批次及其需求覆盖结果行。 */
    void createRun(CoverageRun run, List<CoverageLine> lines);

    /** 与覆盖批次同事务保存行业口径和贡献行。 */
    void saveInsights(UUID workspaceId, UUID runId, List<IndustrySnapshot> snapshots);
    /** 只读取指定空间内已冻结的行业结果。 */
    List<IndustrySnapshot> insights(UUID workspaceId, UUID runId);

    /** 查询某覆盖批次的全部需求覆盖结果行。 */
    List<CoverageLine> listLines(UUID workspaceId, UUID runId);

    /** 按标识查询缺口。 */
    Optional<Gap> findGap(UUID workspaceId, UUID gapId);

    /** 对缺口加行级锁并查询，用于预占、释放、履行和同步的并发控制。 */
    Optional<Gap> lockGap(UUID workspaceId, UUID gapId);

    /** 按计划、需求与受众查询唯一缺口。 */
    Optional<Gap> findGap(UUID workspaceId, UUID planId, UUID requirementId, String audience);

    /** 分页列出计划下的缺口，offset 为跳过条数，limit 为最大返回条数。 */
    List<Gap> listGaps(UUID workspaceId, UUID planId, long offset, int limit);

    /** 查询计划下全部开放缺口，用于关闭已停用或已改为可选的需求缺口。 */
    List<Gap> listOpenGaps(UUID workspaceId, UUID planId);

    /** 创建新缺口并返回持久化结果。 */
    Gap createGap(Gap gap);

    /** 更新缺口数量与状态并返回持久化结果。 */
    Gap updateGap(Gap gap);
}
