package com.contentaiops.platform.infrastructure.persistence.repository;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.port.out.planning.PlanningRepository;
import com.contentaiops.platform.domain.asset.ContentTypeRule;
import com.contentaiops.platform.domain.planning.*;
import com.contentaiops.platform.infrastructure.mapper.PlanningMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
public class PlanningRepositoryImpl implements PlanningRepository {
    private final PlanningMapper mapper;
    private final ObjectMapper json;
    private final com.contentaiops.platform.infrastructure.mapper.PlanningHistoryMapper history;

    /** 创建计划仓储并注入 Mapper 与 ObjectMapper，禁用日期时间戳序列化。 */
    public PlanningRepositoryImpl(
            PlanningMapper mapper,
            ObjectMapper json,
            com.contentaiops.platform.infrastructure.mapper.PlanningHistoryMapper history) {
        this.mapper = mapper;
        this.history = history;
        this.json = json.copy().disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    /** 按实际执行时的结构保存，不从当前装配重建。 */
    @Override
    public void saveInsights(UUID workspaceId, UUID runId, List<IndustrySnapshot> snapshots) {
        history.saveInsights(workspaceId, runId, write(snapshots));
    }
    /** 老批次与纯通用计划都没有行业统计。 */
    @Override
    public List<IndustrySnapshot> insights(UUID workspaceId, UUID runId) {
        var payload = history.insights(workspaceId, runId);
        return payload == null ? List.of() : read(payload, new TypeReference<List<IndustrySnapshot>>() {});
    }

    /** 查询当前输入水位。 */
    @Override
    public long inputEpoch(UUID workspaceId) {
        return history.epoch(workspaceId);
    }
    /** 登记不可变的需求基线。 */
    @Override
    public void registerDeadlines(UUID workspaceId, UUID planId, boolean afterBaseline) {
        history.register(workspaceId, planId, afterBaseline);
    }
    /** 完成到期项留档。 */
    @Override
    public void freezeDeadlines(UUID workspaceId, UUID planId) {
        history.freeze(workspaceId, planId, CoverageCalculator.RULES_VERSION);
    }
    /** 读取需求履约证据。 */
    @Override
    public List<DeadlineSnapshot> deadlines(UUID workspaceId, UUID planId) {
        return history.deadlines(workspaceId, planId);
    }
    /** 跨空间调度只返回工作空间与计划身份，后续按空间加锁处理。 */
    @Override
    public List<PreparationPlan> dueDeadlinePlans() {
        return mapper.dueDeadlineRows().stream().map(this::plan).toList();
    }

    /** 锁定计划行，计划不存在时抛出未找到异常。 */
    @Override
    public void lockPlan(UUID workspaceId, UUID planId) {
        if (mapper.lockPlan(workspaceId, planId) == null) {
            throw new ApplicationExceptions.NotFound("计划不存在");
        }
    }

    /** 按工作空间与计划 ID 查询计划。 */
    @Override
    public Optional<PreparationPlan> findPlan(UUID workspaceId, UUID planId) {
        return Optional.ofNullable(mapper.findPlan(workspaceId, planId)).map(this::plan);
    }

    /** 按工作空间、创建人与幂等请求键查询计划。 */
    @Override
    public Optional<PreparationPlan> findPlanByRequest(UUID workspaceId, UUID actorId, UUID requestKey) {
        return Optional.ofNullable(mapper.findPlanByRequest(workspaceId, actorId, requestKey))
                .map(this::plan);
    }

    /** 按创建时间与 ID 倒序分页查询工作空间计划。 */
    @Override
    public List<PreparationPlan> listPlans(UUID workspaceId, long offset, int limit) {
        return mapper.listPlans(workspaceId, offset, limit).stream()
                .map(this::plan)
                .toList();
    }

    /** 写入新计划。 */
    @Override
    public void createPlan(PreparationPlan plan) {
        mapper.insertPlan(planRow(plan));
    }

    /** 以乐观锁更新计划，影响行数不为 1 时抛出并发冲突异常。 */
    @Override
    public void updatePlan(PreparationPlan plan) {
        // 乐观锁不匹配或记录不存在时抛出并发冲突
        if (mapper.updatePlan(planRow(plan)) != 1) {
            throw new ApplicationExceptions.Conflict("计划已被其他请求修改，请刷新后重试");
        }
    }

    /** 按工作空间、计划与需求 ID 查询需求。 */
    @Override
    public Optional<PlanRequirement> findRequirement(UUID workspaceId, UUID planId, UUID requirementId) {
        return Optional.ofNullable(mapper.findRequirement(workspaceId, planId, requirementId))
                .map(this::requirement);
    }

    /** 按工作空间、计划与稳定业务键查询需求。 */
    @Override
    public Optional<PlanRequirement> findRequirementByKey(UUID workspaceId, UUID planId, String stableKey) {
        return Optional.ofNullable(mapper.findRequirementByKey(workspaceId, planId, stableKey))
                .map(this::requirement);
    }

    /** 查询计划的需求及其当前修订快照，并还原为领域对象。 */
    @Override
    public List<RequirementSnapshot> listSnapshots(UUID workspaceId, UUID planId, boolean activeOnly) {
        // 组装需求与当前修订快照，并解析验收项 JSON
        return mapper.listSnapshotRows(workspaceId, planId, activeOnly).stream()
                .map(row -> new RequirementSnapshot(
                        new PlanRequirement(
                                row.id,
                                row.workspaceId,
                                row.planId,
                                row.stableKey,
                                row.currentRevisionNo,
                                RequirementStatus.valueOf(row.status),
                                row.requirementCreatedBy,
                                row.requirementCreatedAt,
                                row.requirementUpdatedBy,
                                row.requirementUpdatedAt,
                                row.lockVersion),
                        new RequirementRevision(
                                row.revisionId,
                                row.workspaceId,
                                row.id,
                                row.revisionNo,
                                row.revisionTitle,
                                row.revisionTypeCode,
                                matchFields(row.matchFields),
                                row.exclusive,
                                row.revisionQuantity,
                                row.revisionRequired,
                                row.revisionDeadlineAt,
                                read(row.revisionAcceptanceItems, new TypeReference<List<String>>() {}),
                                row.revisionChangeReason,
                                row.revisionCreatedBy,
                                row.revisionCreatedAt,
                                row.typeRule == null ? null : read(row.typeRule, ContentTypeRule.class))))
                .toList();
    }

    /** 查询单个需求及其当前修订组成的需求快照。 */
    @Override
    public Optional<RequirementSnapshot> findCurrentSnapshot(UUID workspaceId, UUID planId, UUID requirementId) {
        // 按需求当前修订号加载不可变修订并组装快照
        return findRequirement(workspaceId, planId, requirementId)
                .map(requirement -> new RequirementSnapshot(
                        requirement,
                        revision(mapper.findRevision(workspaceId, requirement.id(), requirement.currentRevisionNo()))));
    }

    /** 同时写入需求稳定身份行与首个需求修订。 */
    @Override
    public void createRequirement(PlanRequirement requirement, RequirementRevision revision) {
        mapper.insertRequirement(requirementRow(requirement));
        insertRevision(revision);
    }

    /** 追加新需求修订并以乐观锁更新需求当前修订号，冲突时抛出并发冲突异常。 */
    @Override
    public void reviseRequirement(PlanRequirement requirement, RequirementRevision revision) {
        // 先追加不可变修订，再以乐观锁切换当前修订号
        insertRevision(revision);
        // 需求已被其他请求修改时抛出并发冲突
        if (mapper.updateRequirement(requirementRow(requirement)) != 1) {
            throw new ApplicationExceptions.Conflict("需求已被其他请求修改，请刷新后重试");
        }
    }

    /** 统计计划下有效需求数量。 */
    @Override
    public int activeRequirementCount(UUID workspaceId, UUID planId) {
        return mapper.activeRequirementCount(workspaceId, planId);
    }

    /** 按工作空间、计划与批次 ID 查询覆盖计算批次。 */
    @Override
    public Optional<CoverageRun> findRun(UUID workspaceId, UUID planId, UUID runId) {
        return Optional.ofNullable(mapper.findRun(workspaceId, planId, runId)).map(this::run);
    }

    /** 按工作空间、创建人与幂等请求键查询覆盖计算批次。 */
    @Override
    public Optional<CoverageRun> findRunByRequest(UUID workspaceId, UUID actorId, UUID requestKey) {
        return Optional.ofNullable(mapper.findRunByRequest(workspaceId, actorId, requestKey))
                .map(this::run);
    }

    /** 查询计划最近一次完成的覆盖计算批次。 */
    @Override
    public Optional<CoverageRun> latestRun(UUID workspaceId, UUID planId) {
        return Optional.ofNullable(mapper.latestRun(workspaceId, planId)).map(this::run);
    }

    /** 按批次号倒序分页查询覆盖计算批次。 */
    @Override
    public List<CoverageRun> listRuns(UUID workspaceId, UUID planId, long offset, int limit) {
        return mapper.listRuns(workspaceId, planId, offset, limit).stream()
                .map(this::run)
                .toList();
    }

    /** 计算计划下一个覆盖批次号。 */
    @Override
    public int nextRunNumber(UUID workspaceId, UUID planId) {
        return mapper.nextRunNumber(workspaceId, planId);
    }

    /** 同时写入覆盖计算批次及其覆盖结果行。 */
    @Override
    public void createRun(CoverageRun run, List<CoverageLine> lines) {
        mapper.insertRun(runRow(run));
        // 逐行写入覆盖结果行并绑定批次 ID
        for (CoverageLine line : lines) {
            mapper.insertLine(lineRow(run.id(), line));
        }
    }

    /** 查询覆盖批次的结果行并还原为领域对象。 */
    @Override
    public List<CoverageLine> listLines(UUID workspaceId, UUID runId) {
        return mapper.listLines(workspaceId, runId).stream().map(this::line).toList();
    }

    /** 按工作空间与缺口 ID 查询缺口。 */
    @Override
    public Optional<Gap> findGap(UUID workspaceId, UUID gapId) {
        return Optional.ofNullable(mapper.findGap(workspaceId, gapId)).map(this::gap);
    }

    /** 锁定缺口行，命中时返回最新领域缺口，不存在时返回空。 */
    @Override
    public Optional<Gap> lockGap(UUID workspaceId, UUID gapId) {
        // 行锁未命中说明缺口不存在
        if (mapper.lockGap(workspaceId, gapId) == null) return Optional.empty();
        return findGap(workspaceId, gapId);
    }

    /** 按工作空间、计划、需求与受众定位缺口。 */
    @Override
    public Optional<Gap> findGap(UUID workspaceId, UUID planId, UUID requirementId, String audience) {
        return Optional.ofNullable(mapper.findGapByKey(workspaceId, planId, requirementId, audience))
                .map(this::gap);
    }

    /** 分页查询计划缺口并还原为领域对象。 */
    @Override
    public List<Gap> listGaps(UUID workspaceId, UUID planId, long offset, int limit) {
        return mapper.listGaps(workspaceId, planId, offset, limit).stream()
                .map(this::gap)
                .toList();
    }

    /** 查询计划下全部 OPEN 缺口。 */
    @Override
    public List<Gap> listOpenGaps(UUID workspaceId, UUID planId) {
        return mapper.listOpenGaps(workspaceId, planId).stream().map(this::gap).toList();
    }

    /** 写入新缺口并返回领域对象。 */
    @Override
    public Gap createGap(Gap gap) {
        mapper.insertGap(gapRow(gap));
        return gap;
    }

    /** 以乐观锁更新缺口，影响行数不为 1 时抛出并发冲突异常。 */
    @Override
    public Gap updateGap(Gap gap) {
        // 乐观锁不匹配或记录不存在时抛出并发冲突
        if (mapper.updateGap(gapRow(gap)) != 1) {
            throw new ApplicationExceptions.Conflict("缺口已被其他请求修改，请刷新后重试");
        }
        return gap;
    }

    /** 将计划行还原为领域计划对象。 */
    private PreparationPlan plan(PlanRow row) {
        return new PreparationPlan(
                row.id,
                row.workspaceId,
                row.title,
                row.purpose,
                row.audience,
                row.channel,
                row.region,
                row.timezone,
                row.useFrom,
                row.useUntil,
                row.preparationDeadline,
                row.ownerId,
                PlanStatus.valueOf(row.status),
                row.revisionNo,
                row.requestKey,
                row.createdBy,
                row.createdAt,
                row.updatedBy,
                row.updatedAt,
                row.lockVersion);
    }

    /** 将领域计划转换为持久化行。 */
    private PlanRow planRow(PreparationPlan plan) {
        PlanRow row = new PlanRow();
        row.id = plan.id();
        row.workspaceId = plan.workspaceId();
        row.title = plan.title();
        row.purpose = plan.purpose();
        row.audience = plan.audience();
        row.channel = plan.channel();
        row.region = plan.region();
        row.timezone = plan.timezone();
        row.useFrom = plan.useFrom();
        row.useUntil = plan.useUntil();
        row.preparationDeadline = plan.preparationDeadline();
        row.ownerId = plan.ownerId();
        row.status = plan.status().name();
        row.revisionNo = plan.revisionNo();
        row.requestKey = plan.requestKey();
        row.createdBy = plan.createdBy();
        row.createdAt = plan.createdAt();
        row.updatedBy = plan.updatedBy();
        row.updatedAt = plan.updatedAt();
        row.lockVersion = plan.lockVersion();
        return row;
    }

    /** 将需求行还原为领域需求对象。 */
    private PlanRequirement requirement(RequirementRow row) {
        return new PlanRequirement(
                row.id,
                row.workspaceId,
                row.planId,
                row.stableKey,
                row.currentRevisionNo,
                RequirementStatus.valueOf(row.status),
                row.createdBy,
                row.createdAt,
                row.updatedBy,
                row.updatedAt,
                row.lockVersion);
    }

    /** 将领域需求转换为持久化行。 */
    private RequirementRow requirementRow(PlanRequirement requirement) {
        RequirementRow row = new RequirementRow();
        row.id = requirement.id();
        row.workspaceId = requirement.workspaceId();
        row.planId = requirement.planId();
        row.stableKey = requirement.stableKey();
        row.currentRevisionNo = requirement.currentRevisionNo();
        row.status = requirement.status().name();
        row.createdBy = requirement.createdBy();
        row.createdAt = requirement.createdAt();
        row.updatedBy = requirement.updatedBy();
        row.updatedAt = requirement.updatedAt();
        row.lockVersion = requirement.lockVersion();
        return row;
    }

    /** 将需求修订行还原为领域修订对象，缺少修订时抛出非法状态异常。 */
    private RequirementRevision revision(RequirementRevisionRow row) {
        if (row == null) throw new IllegalStateException("需求修订不存在");
        return new RequirementRevision(
                row.id,
                row.workspaceId,
                row.requirementId,
                row.revisionNo,
                row.title,
                row.typeCode,
                matchFields(row.matchFields),
                row.exclusive,
                row.quantity,
                row.required,
                row.deadlineAt,
                read(row.acceptanceItems, new TypeReference<List<String>>() {}),
                row.changeReason,
                row.createdBy,
                row.createdAt,
                row.typeRule == null ? null : read(row.typeRule, ContentTypeRule.class));
    }

    /** 历史修订没有扩展记录，仍按原类型匹配。 */
    private Map<String, String> matchFields(String value) {
        return value == null ? Map.of() : read(value, new TypeReference<Map<String, String>>() {});
    }

    /** 与修订共用应用事务，禁止后续修改已派单的匹配条件。 */
    private void insertRevision(RequirementRevision revision) {
        RequirementRevisionRow row = revisionRow(revision);
        mapper.insertRevision(row);
        if (revision.typeRule() != null)
            mapper.bindType(row, revision.typeRule().revision());
        if (!revision.matchFields().isEmpty() || revision.exclusive()) {
            row.matchFields = write(revision.matchFields());
            row.exclusive = revision.exclusive();
            mapper.insertMatching(row);
        }
    }

    /** 将领域需求修订转换为持久化行，验收项序列化为 JSON。 */
    private RequirementRevisionRow revisionRow(RequirementRevision revision) {
        RequirementRevisionRow row = new RequirementRevisionRow();
        row.id = revision.id();
        row.workspaceId = revision.workspaceId();
        row.requirementId = revision.requirementId();
        row.revisionNo = revision.revisionNo();
        row.title = revision.title();
        row.typeCode = revision.typeCode();
        row.quantity = revision.quantity();
        row.required = revision.required();
        row.deadlineAt = revision.deadlineAt();
        row.acceptanceItems = write(revision.acceptanceItems());
        row.changeReason = revision.changeReason();
        row.createdBy = revision.createdBy();
        row.createdAt = revision.createdAt();
        return row;
    }

    /** 将覆盖批次行还原为领域批次对象并反序列化 JSON 快照。 */
    private CoverageRun run(CoverageRunRow row) {
        return new CoverageRun(
                row.id,
                row.workspaceId,
                row.planId,
                row.planRevisionNo,
                row.runNumber,
                row.rulesVersion,
                row.asOf,
                read(row.inputWatermark, new TypeReference<Map<String, Object>>() {}),
                row.channelReadinessStatus,
                read(row.summary, CoverageSummary.class),
                read(row.planSnapshot, PreparationPlan.class),
                row.requestKey,
                CoverageRunStatus.valueOf(row.status),
                row.createdBy,
                row.createdAt);
    }

    /** 将领域覆盖批次转换为持久化行并序列化 JSON 快照。 */
    private CoverageRunRow runRow(CoverageRun run) {
        CoverageRunRow row = new CoverageRunRow();
        row.id = run.id();
        row.workspaceId = run.workspaceId();
        row.planId = run.planId();
        row.planRevisionNo = run.planRevisionNo();
        row.runNumber = run.runNumber();
        row.rulesVersion = run.rulesVersion();
        row.asOf = run.asOf();
        row.inputWatermark = write(run.inputWatermark());
        row.channelReadinessStatus = run.channelReadinessStatus();
        row.summary = write(run.summary());
        row.planSnapshot = write(run.planSnapshot());
        row.requestKey = run.requestKey();
        row.status = run.status().name();
        row.createdBy = run.createdBy();
        row.createdAt = run.createdAt();
        return row;
    }

    /** 将覆盖结果行还原为领域结果并反序列化排除项与选中列表 JSON。 */
    private CoverageLine line(CoverageLineRow row) {
        return new CoverageLine(
                row.id,
                row.workspaceId,
                row.runId,
                row.requirementId,
                row.requirementRevisionId,
                row.stableKey,
                row.title,
                row.typeCode,
                row.requiredItem,
                row.deadlineAt,
                row.requiredQuantity,
                row.eligibleQuantity,
                row.readyQuantity,
                row.missingQuantity,
                row.pendingListingQuantity,
                read(row.exclusions, new TypeReference<List<CoverageExclusion>>() {}),
                read(row.selectedVersionIds, new TypeReference<List<UUID>>() {}),
                read(row.selectedAssetIds, new TypeReference<List<UUID>>() {}));
    }

    /** 将领域覆盖结果转换为持久化行，排除项与选中列表序列化为 JSON。 */
    private CoverageLineRow lineRow(UUID runId, CoverageLine line) {
        CoverageLineRow row = new CoverageLineRow();
        row.id = line.id();
        row.workspaceId = line.workspaceId();
        row.runId = runId;
        row.requirementId = line.requirementId();
        row.requirementRevisionId = line.requirementRevisionId();
        row.stableKey = line.stableKey();
        row.title = line.title();
        row.typeCode = line.typeCode();
        row.requiredItem = line.required();
        row.deadlineAt = line.deadlineAt();
        row.requiredQuantity = line.requiredQuantity();
        row.eligibleQuantity = line.eligibleQuantity();
        row.readyQuantity = line.readyQuantity();
        row.missingQuantity = line.missingQuantity();
        row.pendingListingQuantity = line.pendingListingQuantity();
        row.exclusions = write(line.exclusions());
        row.selectedVersionIds = write(line.selectedVersionIds());
        row.selectedAssetIds = write(line.selectedAssetIds());
        return row;
    }

    /** 将缺口行还原为领域缺口对象。 */
    private Gap gap(GapRow row) {
        return new Gap(
                row.id,
                row.workspaceId,
                row.planId,
                row.requirementId,
                row.requirementRevisionId,
                row.latestRunId,
                row.stableKey,
                row.audience,
                GapStatus.valueOf(row.status),
                row.episode,
                row.missingQuantity,
                row.reservedQuantity,
                row.fulfilledQuantity,
                row.lastClosedAt,
                row.closedAt,
                row.createdAt,
                row.updatedAt,
                row.lockVersion);
    }

    /** 将领域缺口转换为持久化行。 */
    private GapRow gapRow(Gap gap) {
        GapRow row = new GapRow();
        row.id = gap.id();
        row.workspaceId = gap.workspaceId();
        row.planId = gap.planId();
        row.requirementId = gap.requirementId();
        row.requirementRevisionId = gap.requirementRevisionId();
        row.latestRunId = gap.latestRunId();
        row.stableKey = gap.stableKey();
        row.audience = gap.audience();
        row.status = gap.status().name();
        row.episode = gap.episode();
        row.missingQuantity = gap.missingQuantity();
        row.reservedQuantity = gap.reservedQuantity();
        row.fulfilledQuantity = gap.fulfilledQuantity();
        row.lastClosedAt = gap.lastClosedAt();
        row.closedAt = gap.closedAt();
        row.createdAt = gap.createdAt();
        row.updatedAt = gap.updatedAt();
        row.lockVersion = gap.lockVersion();
        return row;
    }

    /** 将对象序列化为 JSON 文本，失败时抛出非法状态异常。 */
    private String write(Object value) {
        // 序列化计划相关 JSON 快照，失败转换为非法状态异常
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("无法保存计划快照", exception);
        }
    }

    /** 将 JSON 文本反序列化为指定类型，失败时抛出非法状态异常。 */
    private <T> T read(String value, Class<T> type) {
        // 反序列化计划相关 JSON 快照，失败转换为非法状态异常
        try {
            return json.readValue(value, type);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("无法读取计划快照", exception);
        }
    }

    /** 将 JSON 文本反序列化为泛型类型，失败时抛出非法状态异常。 */
    private <T> T read(String value, TypeReference<T> type) {
        // 反序列化计划相关 JSON 快照，失败转换为非法状态异常
        try {
            return json.readValue(value, type);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("无法读取计划快照", exception);
        }
    }
}
