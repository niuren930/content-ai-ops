package com.contentaiops.platform.application.planning;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.distribution.ReleaseQueryService;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.extension.CoverageExtensions;
import com.contentaiops.platform.application.pagination.*;
import com.contentaiops.platform.application.port.out.planning.*;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.planning.*;
import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 编排计划配置、需求修订、覆盖批次计算和持续缺口维护。 */
@Service
public class PlanningApplicationService {
    /** 已启用的行业规则与历史绑定。 */
    private final CoverageExtensions industry;

    private static final String RULES_VERSION = CoverageCalculator.RULES_VERSION;

    private final PlanningRepository planning;
    private final PlanningCandidateRepository candidates;
    private final WorkspaceRepository workspaces;
    private final WorkspaceAccessService access;
    private final AuditService audit;
    private final ReleaseQueryService distribution;
    private final Clock clock;

    /** 注入计划持久化端口、候选查询、成员服务、审计服务、分发服务与系统时钟。 */
    public PlanningApplicationService(
            PlanningRepository planning,
            PlanningCandidateRepository candidates,
            WorkspaceRepository workspaces,
            WorkspaceAccessService access,
            AuditService audit,
            ReleaseQueryService distribution,
            Clock clock,
            CoverageExtensions industry) {
        this.industry = industry;
        this.planning = planning;
        this.candidates = candidates;
        this.workspaces = workspaces;
        this.access = access;
        this.audit = audit;
        this.distribution = distribution;
        this.clock = clock;
    }

    /** 分页查询工作空间下的准备计划，要求调用者具备计划查看权限。 */
    @Transactional(readOnly = true)
    public PageResult<PreparationPlan> listPlans(
            UUID workspaceId, PageRequest page, UUID actorId, RequestMetadata request) {
        // 先校验计划查看权限，再按分页窗口拉取
        access.require(workspaceId, actorId, WorkspacePermission.PLAN_READ, request);
        return PageResult.fromFetched(planning.listPlans(workspaceId, page.offset(), page.fetchSize()), page);
    }

    /** 查询单个准备计划详情，计划不存在时抛出未找到异常。 */
    @Transactional(readOnly = true)
    public PreparationPlan getPlan(UUID workspaceId, UUID planId, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.PLAN_READ, request);
        return requirePlan(workspaceId, planId);
    }

    /** 创建准备计划；负责人为空时默认为创建人，同人同幂等键且配置一致时返回已有计划。 */
    @Transactional
    public PreparationPlan createPlan(
            UUID workspaceId,
            UUID requestKey,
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
            UUID actorId,
            RequestMetadata request) {
        // 校验计划管理权限，负责人缺省为创建人且需为本空间有效成员
        access.require(workspaceId, actorId, WorkspacePermission.PLAN_MANAGE, request);
        UUID resolvedOwner = ownerId == null ? actorId : ownerId;
        requireActiveMember(workspaceId, resolvedOwner, "计划负责人");
        OffsetDateTime now = OffsetDateTime.now(clock);
        PreparationPlan requested = PreparationPlan.create(
                workspaceId,
                title,
                purpose,
                audience,
                channel,
                region,
                timezone,
                useFrom,
                useUntil,
                preparationDeadline,
                resolvedOwner,
                requestKey,
                actorId,
                now);
        // 幂等校验：同一创建人与幂等键只能对应同一份计划配置
        PreparationPlan existing =
                planning.findPlanByRequest(workspaceId, actorId, requestKey).orElse(null);
        if (existing != null) {
            if (!samePlanRequest(existing, requested)) {
                throw new ApplicationExceptions.Conflict("同一幂等键不能用于不同的计划配置");
            }
            return existing;
        }
        // 持久化新计划并记录审计
        planning.createPlan(requested);
        audit.recordSuccess(
                AuditContext.actor(workspaceId, actorId, request), AuditAction.PLAN_CREATE, "Plan", requested.id());
        return requested;
    }

    /** 更新计划配置并递增修订；通过行锁与乐观锁版本校验避免并发覆盖。 */
    @Transactional
    public PreparationPlan updatePlan(
            UUID workspaceId,
            UUID planId,
            long expectedVersion,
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
            UUID actorId,
            RequestMetadata request) {
        // 校验计划管理权限并确认新负责人为有效成员
        access.require(workspaceId, actorId, WorkspacePermission.PLAN_MANAGE, request);
        requireActiveMember(workspaceId, ownerId, "计划负责人");
        // 锁定计划后校验乐观锁版本，防止并发更新
        workspaces.lockQualification(workspaceId);
        planning.lockPlan(workspaceId, planId);
        PreparationPlan current = requirePlan(workspaceId, planId);
        requireVersion(current.lockVersion(), expectedVersion, "计划");
        PreparationPlan revised = current.revise(
                title,
                purpose,
                audience,
                channel,
                region,
                timezone,
                useFrom,
                useUntil,
                preparationDeadline,
                ownerId,
                actorId,
                OffsetDateTime.now(clock));
        // 保存修订并记录审计
        planning.updatePlan(revised);
        audit.recordSuccess(AuditContext.actor(workspaceId, actorId, request), AuditAction.PLAN_UPDATE, "Plan", planId);
        return revised;
    }

    /** 启用计划，领域规则要求至少存在一项有效需求方可启用。 */
    @Transactional
    public PreparationPlan activatePlan(
            UUID workspaceId, UUID planId, long expectedVersion, UUID actorId, RequestMetadata request) {
        // 校验计划管理权限，加锁并校验乐观锁版本
        access.require(workspaceId, actorId, WorkspacePermission.PLAN_MANAGE, request);
        workspaces.lockQualification(workspaceId);
        planning.lockPlan(workspaceId, planId);
        PreparationPlan current = requirePlan(workspaceId, planId);
        requireVersion(current.lockVersion(), expectedVersion, "计划");
        OffsetDateTime now = OffsetDateTime.now(clock);
        // 传入有效需求数量，由领域对象校验并完成启用状态流转
        PreparationPlan activated = current.activate(now, planning.activeRequirementCount(workspaceId, planId));
        planning.updatePlan(activated);
        planning.registerDeadlines(workspaceId, planId, false);
        audit.recordSuccess(AuditContext.actor(workspaceId, actorId, request), AuditAction.PLAN_UPDATE, "Plan", planId);
        return activated;
    }

    /** 只向有计划管理权限的录入者返回当前已启用的需求规则。 */
    @Transactional(readOnly = true)
    public List<CoverageExtensions.Choice> choices(UUID ws, UUID actor, RequestMetadata request) {
        access.require(ws, actor, WorkspacePermission.PLAN_MANAGE, request);
        return industry.choices(ws);
    }

    /** 分页查询计划下的需求快照，要求计划查看权限。 */
    @Transactional(readOnly = true)
    public PageResult<RequirementSnapshot> listRequirements(
            UUID workspaceId, UUID planId, PageRequest page, UUID actorId, RequestMetadata request) {
        // 校验计划查看权限并确认计划存在
        access.require(workspaceId, actorId, WorkspacePermission.PLAN_READ, request);
        requirePlan(workspaceId, planId);
        // 仓储一次返回全部快照，再按分页窗口截取
        List<RequirementSnapshot> all = planning.listSnapshots(workspaceId, planId, false);
        int start = (int) Math.min(page.offset(), all.size());
        int end = Math.min(start + page.fetchSize(), all.size());
        return PageResult.fromFetched(all.subList(start, end), page);
    }

    /** 为计划新增需求并写入首版修订；稳定键幂等，重复请求配置一致时返回已有生效需求。 */
    @Transactional
    public RequirementSnapshot createRequirement(
            UUID workspaceId,
            UUID planId,
            String stableKey,
            String title,
            String typeCode,
            Map<String, String> matchFields,
            Boolean exclusive,
            Long bindingEpoch,
            int quantity,
            boolean required,
            OffsetDateTime deadlineAt,
            List<String> acceptanceItems,
            String changeReason,
            UUID actorId,
            RequestMetadata request) {
        // 校验计划管理权限，锁定计划并校验计划状态与截止时间
        access.require(workspaceId, actorId, WorkspacePermission.PLAN_MANAGE, request);
        workspaces.lockQualification(workspaceId);
        planning.lockPlan(workspaceId, planId);
        PreparationPlan plan = requirePlan(workspaceId, planId);
        requireMutablePlan(plan);
        ensureDeadlineWithinPlan(plan, deadlineAt);
        OffsetDateTime now = OffsetDateTime.now(clock);
        // 预先构造待比较修订，供幂等请求内容比对使用
        RequirementRevision requested = RequirementRevision.create(
                workspaceId,
                UUID.randomUUID(),
                1,
                title,
                typeCode,
                matchFields,
                Boolean.TRUE.equals(exclusive),
                quantity,
                required,
                deadlineAt,
                acceptanceItems,
                changeReason,
                actorId,
                now);
        // 按稳定键做幂等校验：生效且配置一致直接返回，否则判定为冲突
        RequirementSnapshot existing = planning.findRequirementByKey(workspaceId, planId, stableKey)
                .map(requirement -> new RequirementSnapshot(
                        requirement,
                        planning.findCurrentSnapshot(workspaceId, planId, requirement.id())
                                .orElseThrow(() -> new IllegalStateException("需求修订不存在"))
                                .revision()))
                .orElse(null);
        if (existing != null) {
            boolean identical;
            try {
                identical = sameRequirementRevision(
                        existing.revision(),
                        requested.governedBy(existing.revision().typeRule()));
            } catch (IllegalArgumentException mismatch) {
                // 已占用的稳定键即使字段不满足旧规则，仍按同键异参返回冲突。
                identical = false;
            }
            if (existing.requirement().status() == RequirementStatus.ACTIVE
                    && identical
                    && industry.matches(workspaceId, existing.revision().id(), bindingEpoch)) {
                return existing;
            }
            throw new ApplicationExceptions.Conflict("需求稳定键已存在且配置不同");
        }
        // 新建需求身份与首版修订，并同步递增计划修订号
        PlanRequirement requirement = PlanRequirement.create(workspaceId, planId, stableKey, actorId, now);
        RequirementRevision revision = RequirementRevision.create(
                        workspaceId,
                        requirement.id(),
                        requirement.currentRevisionNo(),
                        title,
                        typeCode,
                        matchFields,
                        Boolean.TRUE.equals(exclusive),
                        quantity,
                        required,
                        deadlineAt,
                        acceptanceItems,
                        changeReason,
                        actorId,
                        now)
                .governedBy(workspaces.contentType(workspaceId, typeCode).orElse(null));
        // 持久化需求与修订、更新计划修订并记录审计
        planning.createRequirement(requirement, revision);
        industry.bind(revision, null, false, bindingEpoch);
        if (plan.status() == PlanStatus.ACTIVE) planning.registerDeadlines(workspaceId, planId, true);
        planning.updatePlan(revisePlanForRequirement(plan, actorId, now));
        audit.recordSuccess(
                AuditContext.actor(workspaceId, actorId, request),
                AuditAction.REQUIREMENT_WRITE,
                "Requirement",
                requirement.id());
        return new RequirementSnapshot(requirement, revision);
    }

    /** 修订需求状态与内容并追加不可变修订；启用中的计划不允许停用最后一项有效需求。 */
    @Transactional
    public RequirementSnapshot updateRequirement(
            UUID workspaceId,
            UUID planId,
            UUID requirementId,
            long expectedVersion,
            RequirementStatus nextStatus,
            String title,
            String typeCode,
            Map<String, String> matchFields,
            Boolean exclusive,
            Long bindingEpoch,
            int quantity,
            boolean required,
            OffsetDateTime deadlineAt,
            List<String> acceptanceItems,
            String changeReason,
            UUID actorId,
            RequestMetadata request) {
        // 校验计划管理权限，锁定计划并校验可修改状态与截止时间
        access.require(workspaceId, actorId, WorkspacePermission.PLAN_MANAGE, request);
        workspaces.lockQualification(workspaceId);
        planning.lockPlan(workspaceId, planId);
        PreparationPlan plan = requirePlan(workspaceId, planId);
        requireMutablePlan(plan);
        ensureDeadlineWithinPlan(plan, deadlineAt);
        // 读取需求并校验乐观锁版本
        PlanRequirement current = planning.findRequirement(workspaceId, planId, requirementId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound("需求不存在"));
        requireVersion(current.lockVersion(), expectedVersion, "需求");
        // 已有客户端可能只修改数量或状态。省略的匹配规则必须继承，显式空对象才清除条件。
        RequirementRevision prior = null;
        if (matchFields == null
                || exclusive == null
                || nextStatus == RequirementStatus.INACTIVE
                || industry.hasBindings(workspaceId)) {
            prior = planning.findCurrentSnapshot(workspaceId, planId, requirementId)
                    .orElseThrow(() -> new ApplicationExceptions.NotFound("需求修订不存在"))
                    .revision();
            if (matchFields == null) matchFields = prior.matchFields();
            if (exclusive == null) exclusive = prior.exclusive();
        }
        // 启用中的计划必须至少保留一项有效需求，避免停用最后一项
        if (plan.status() == PlanStatus.ACTIVE
                && current.status() == RequirementStatus.ACTIVE
                && nextStatus == RequirementStatus.INACTIVE
                && planning.activeRequirementCount(workspaceId, planId) == 1) {
            throw new ApplicationExceptions.Conflict("启用中的计划至少需要保留一项有效需求");
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        // 生成不可变修订并保存需求状态，同时递增计划修订号
        PlanRequirement revised = current.revise(nextStatus, actorId, now);
        RequirementRevision revision = RequirementRevision.create(
                workspaceId,
                requirementId,
                revised.currentRevisionNo(),
                title,
                typeCode,
                matchFields,
                Boolean.TRUE.equals(exclusive),
                quantity,
                required,
                deadlineAt,
                acceptanceItems,
                changeReason,
                actorId,
                now);
        // 停用既有需求不应被后续停用的资料类型阻塞。重新启用须符合最新配置。
        var rule = nextStatus == RequirementStatus.INACTIVE && prior.typeCode().equals(typeCode)
                ? prior.typeRule()
                : workspaces.contentType(workspaceId, typeCode).orElse(null);
        revision = revision.governedBy(rule);
        planning.reviseRequirement(revised, revision);
        industry.bind(revision, prior, nextStatus == RequirementStatus.INACTIVE, bindingEpoch);
        if (plan.status() == PlanStatus.ACTIVE) planning.registerDeadlines(workspaceId, planId, true);
        planning.updatePlan(revisePlanForRequirement(plan, actorId, now));
        audit.recordSuccess(
                AuditContext.actor(workspaceId, actorId, request),
                AuditAction.REQUIREMENT_WRITE,
                "Requirement",
                requirementId);
        return new RequirementSnapshot(revised, revision);
    }

    /** 执行覆盖计算并同步持续缺口；使用幂等键防重，并通过资格锁与计划锁串行化并发计算。 */
    @Transactional
    public CoverageView recalculate(
            UUID workspaceId, UUID planId, UUID requestKey, UUID actorId, RequestMetadata request) {
        // 校验覆盖计算权限，依次加资格锁和计划锁以串行化资格变更与覆盖写入
        access.require(workspaceId, actorId, WorkspacePermission.COVERAGE_RUN, request);
        workspaces.lockQualification(workspaceId);
        access.require(workspaceId, actorId, WorkspacePermission.COVERAGE_RUN, request);
        planning.lockPlan(workspaceId, planId);
        PreparationPlan plan = requirePlan(workspaceId, planId);
        // 幂等校验：同一操作人的幂等键只能指向同一计划，重复请求直接返回原批次
        CoverageRun existing =
                planning.findRunByRequest(workspaceId, actorId, requestKey).orElse(null);
        if (existing != null) {
            if (!existing.planId().equals(planId)) {
                throw new ApplicationExceptions.Conflict("同一幂等键不能用于不同计划的覆盖计算");
            }
            return coverageView(plan, existing);
        }
        // 只有启用中且使用窗口未结束的计划允许计算覆盖
        if (plan.status() != PlanStatus.ACTIVE) {
            throw new ApplicationExceptions.Conflict("计划启用后才能计算覆盖");
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        if (!plan.useUntil().isAfter(now)) {
            throw new ApplicationExceptions.Conflict("计划使用窗口已结束，不能重新计算");
        }
        // 汇总需求快照、候选版本与已就绪渠道版本，执行覆盖计算
        List<RequirementSnapshot> allSnapshots = planning.listSnapshots(workspaceId, planId, false);
        List<RequirementSnapshot> activeSnapshots = allSnapshots.stream()
                .filter(snapshot -> snapshot.requirement().status() == RequirementStatus.ACTIVE)
                .toList();
        List<CoverageCandidate> candidateList = candidates.list(workspaceId);
        Set<UUID> readyVersionIds = distribution.readyVersionIds(workspaceId, plan);
        Map<String, Object> watermark = new LinkedHashMap<>();
        long epoch = planning.inputEpoch(workspaceId);
        CoverageCalculation calculation = industry.calculate(
                plan,
                allSnapshots,
                candidateList,
                readyVersionIds,
                actorId,
                request,
                "COVERAGE_RUN",
                now,
                epoch,
                watermark);
        // 记录计算输入水位（计划修订、有效需求修订、候选与就绪版本数量及规则版本）
        watermark.put("planRevisionNo", plan.revisionNo());
        watermark.put(
                "requirementRevisions",
                activeSnapshots.stream()
                        .map(snapshot -> Map.of(
                                "requirementId",
                                snapshot.requirement().id().toString(),
                                "revisionNo",
                                snapshot.revision().revisionNo(),
                                "matchFields",
                                snapshot.revision().matchFields(),
                                "exclusive",
                                snapshot.revision().exclusive()))
                        .toList());
        watermark.put("candidateCount", candidateList.size());
        watermark.put("verifiedChannelVersionCount", readyVersionIds.size());
        watermark.put("rulesVersion", RULES_VERSION);
        watermark.put("inputEpoch", epoch);
        watermark.put(
                "readyVersionIds",
                readyVersionIds.stream().map(UUID::toString).sorted().toList());
        // 保存覆盖批次与结果行，同步持续缺口并记录审计
        CoverageRun run = CoverageRun.completed(
                workspaceId,
                plan,
                planning.nextRunNumber(workspaceId, planId),
                RULES_VERSION,
                now,
                watermark,
                calculation.summary(),
                "READY",
                requestKey,
                actorId);
        planning.createRun(run, calculation.lines());
        if (!calculation.industry().isEmpty()) planning.saveInsights(workspaceId, run.id(), calculation.industry());
        synchronizeGaps(workspaceId, plan, allSnapshots, run, calculation.lines(), now);
        audit.recordSuccess(
                AuditContext.actor(workspaceId, actorId, request), AuditAction.COVERAGE_RUN, "CoverageRun", run.id());
        return coverageView(plan, run);
    }

    /** 查询计划最近一次覆盖批次及缺口视图；尚无批次时返回仅含计划与空集合的结果。 */
    @Transactional
    public CoverageView latestCoverage(UUID workspaceId, UUID planId, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.PLAN_READ, request);
        workspaces.lockQualification(workspaceId);
        planning.lockPlan(workspaceId, planId);
        PreparationPlan plan = requirePlan(workspaceId, planId);
        CoverageRun run = planning.latestRun(workspaceId, planId).orElse(null);
        return coverageView(plan, run);
    }

    /** 只保留解释指标所需的计划证据，不携带资产标识、版本列表或业务原文。
     * @param revisionId 具体需求修订
     * @param title 需求标题
     * @param typeCode 资料类型
     * @param required 目标份数
     * @param eligible 已合格份数
     * @param ready 渠道已就绪份数
     * @param missing 仍缺份数
     * @param pending 已合格待上架份数
     * @param exclusions 批次内排除原因与数量
     */
    public record Contribution(
            UUID revisionId,
            String title,
            String typeCode,
            int required,
            int eligible,
            int ready,
            int missing,
            int pending,
            List<CoverageExclusion> exclusions) {}
    /** 当前计划或原批次的行业统计，停用后只读原始事实。
     * @param runId 原覆盖批次
     * @param planRevision 计划修订
     * @param runNumber 计划内批次号
     * @param asOf 原观察时间
     * @param timezone 原计划时区
     * @param inputEpoch 资格水位，早期批次可为空
     * @param stale 已非最近有效批次
     * @param snapshots 按原模块和代次分组的指标
     * @param evidence 参与统计的必需需求行
     */
    public record Insights(
            UUID runId,
            int planRevision,
            int runNumber,
            OffsetDateTime asOf,
            String timezone,
            Long inputEpoch,
            boolean stale,
            List<IndustrySnapshot> snapshots,
            List<Contribution> evidence) {}
    /** 计划页与报告共用同一批数据，按主体实时鉴权，历史查询不调用插件。 */
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Insights insights(UUID ws, UUID planId, UUID runId, UUID actor, RequestMetadata request) {
        access.require(ws, actor, WorkspacePermission.PLAN_READ, request);
        var run = planning.findRun(ws, planId, runId).orElseThrow(() -> new ApplicationExceptions.NotFound("覆盖批次不存在"));
        if (run.status() != CoverageRunStatus.COMPLETED) throw new ApplicationExceptions.Conflict("只能查看已完成的覆盖批次");
        var snapshots = planning.insights(ws, runId);
        var expected = run.inputWatermark().getOrDefault("industrySnapshots", 0);
        if (!(expected instanceof Number count) || count.intValue() != snapshots.size())
            throw new ApplicationExceptions.Conflict("行业统计快照不完整，请联系管理员核对批次");
        var ids = new HashSet<UUID>();
        for (var snapshot : snapshots) for (var group : snapshot.groups()) ids.addAll(group.revisionIds());
        var rows = ids.isEmpty()
                ? List.<Contribution>of()
                : planning.listLines(ws, runId).stream()
                        .filter(l -> l.required() && ids.contains(l.requirementRevisionId()))
                        .map(l -> new Contribution(
                                l.requirementRevisionId(),
                                l.title(),
                                l.typeCode(),
                                l.requiredQuantity(),
                                l.eligibleQuantity(),
                                l.readyQuantity(),
                                l.missingQuantity(),
                                l.pendingListingQuantity(),
                                l.exclusions()))
                        .toList();
        if (rows.size() != ids.size()) throw new ApplicationExceptions.Conflict("行业统计的原始证据不完整");
        var epoch = run.inputWatermark().get("inputEpoch");
        var result = new Insights(
                runId,
                run.planRevisionNo(),
                run.runNumber(),
                run.asOf(),
                run.planSnapshot().timezone(),
                epoch instanceof Number n ? n.longValue() : null,
                outdated(ws, planId, runId),
                snapshots,
                rows);
        audit.recordSuccess(
                AuditContext.actor(ws, actor, request), AuditAction.INDUSTRY_INSIGHTS, "CoverageRun", runId);
        return result;
    }

    /** 问答只允许两种可解释的证据查询。 */
    public enum EvidenceStatus {
        /** 尚缺合格资料。 */
        MISSING,
        /** 合格但尚未上架。 */
        PENDING
    }
    /** 行业工具只返回本次可见的需求修订引用，不授权文件或资产。
     * @param runId 原始批次
     * @param key 工具键
     * @param behavior 使用的原行为版本
     * @param epoch 绑定配置代次
     * @param status 选定的缺件或待上架范围
     * @param revisionIds 受限的原始证据标识
     * @param more 还有更多结果，须到原分组查看
     * @param reason 无匹配原因
     */
    public record ToolAnswer(
            UUID runId,
            String key,
            int behavior,
            long epoch,
            EvidenceStatus status,
            List<UUID> revisionIds,
            boolean more,
            String reason) {}
    /** 查原批次必需行。工具调用前后复核权限及配置，过时结果不能充当本次有效依据。 */
    @Transactional
    public ToolAnswer ask(
            UUID ws,
            UUID plan,
            UUID runId,
            String key,
            long epoch,
            EvidenceStatus status,
            Integer group,
            UUID actor,
            RequestMetadata request) {
        var data = insights(ws, plan, runId, actor, request);
        if (data.stale()) throw new ApplicationExceptions.Conflict("该批次已过时，请先重新计算覆盖");
        var snapshot = data.snapshots().stream()
                .filter(s -> s.epoch() == epoch
                        && s.policy().tools().stream().anyMatch(t -> t.key().equals(key)))
                .findFirst()
                .orElseThrow(() -> new ApplicationExceptions.Conflict("所选批次未启用该行业工具"));
        var tool = snapshot.policy().tools().stream()
                .filter(t -> t.key().equals(key))
                .findFirst()
                .orElseThrow();
        if (group != null && (group < 0 || group >= snapshot.groups().size()))
            throw new ApplicationExceptions.BadRequest("请选择本批次的有效分组");
        var groups =
                group == null ? snapshot.groups() : List.of(snapshot.groups().get(group));
        var ids = new HashSet<UUID>();
        for (var row : groups) ids.addAll(row.revisionIds());
        var selected = data.evidence().stream()
                .filter(r -> ids.contains(r.revisionId())
                        && (status == EvidenceStatus.MISSING ? r.missing() : r.pending()) > 0)
                .map(Contribution::revisionId)
                .limit(tool.maxRows() + 1L)
                .toList();
        var allowed = selected.stream().limit(tool.maxRows()).toList();
        var context = new com.contentaiops.sdk.InvocationContext(
                ws,
                actor.toString(),
                "INDUSTRY_TOOL",
                runId,
                data.inputEpoch(),
                "zh-CN",
                data.timezone(),
                data.asOf().toInstant(),
                snapshot.behavior(),
                epoch,
                request.traceId(),
                java.time.Instant.now().plusMillis(tool.timeoutMs()));
        var result = industry.invoke(ws, snapshot, tool, status.name(), allowed, context);
        access.require(ws, actor, WorkspacePermission.PLAN_READ, request);
        industry.requirePolicy(ws, snapshot);
        if (outdated(ws, plan, runId)) throw new ApplicationExceptions.Conflict("查询期间批次已变化，请重新核对");
        audit.recordSuccess(AuditContext.actor(ws, actor, request), AuditAction.INDUSTRY_TOOL, "CoverageRun", runId);
        return new ToolAnswer(
                runId,
                key,
                snapshot.behavior(),
                epoch,
                status,
                result,
                selected.size() > tool.maxRows(),
                result.isEmpty() ? "NO_MATCH" : null);
    }

    /** 分页查询计划的覆盖批次历史，要求计划查看权限。 */
    @Transactional(readOnly = true)
    public PageResult<CoverageRun> listRuns(
            UUID workspaceId, UUID planId, PageRequest page, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.PLAN_READ, request);
        requirePlan(workspaceId, planId);
        return PageResult.fromFetched(planning.listRuns(workspaceId, planId, page.offset(), page.fetchSize()), page);
    }

    /** 分页查询计划的持续缺口，要求缺口查看权限。 */
    @Transactional(readOnly = true)
    public PageResult<Gap> listGaps(
            UUID workspaceId, UUID planId, PageRequest page, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.GAP_READ, request);
        requirePlan(workspaceId, planId);
        return PageResult.fromFetched(planning.listGaps(workspaceId, planId, page.offset(), page.fetchSize()), page);
    }

    /** 依据本次覆盖结果同步持续缺口：必要且仍缺失的需求创建或更新缺口，已补足或不再需要的开放缺口将缺失量归零。 */
    private void synchronizeGaps(
            UUID workspaceId,
            PreparationPlan plan,
            List<RequirementSnapshot> snapshots,
            CoverageRun run,
            List<CoverageLine> lines,
            OffsetDateTime now) {
        Set<UUID> requiredMissing = new HashSet<>();
        for (CoverageLine line : lines) {
            // 只处理必要需求且仍存在缺失数量的结果行
            if (!line.required() || line.missingQuantity() == 0) continue;
            requiredMissing.add(line.requirementId());
            Gap existing = planning.findGap(workspaceId, plan.id(), line.requirementId(), plan.audience())
                    .orElse(null);
            if (existing == null) {
                // 首次出现缺失时创建开放缺口
                planning.createGap(Gap.createForRun(
                        workspaceId,
                        plan.id(),
                        line.requirementId(),
                        line.requirementRevisionId(),
                        run.id(),
                        line.stableKey(),
                        plan.audience(),
                        line.missingQuantity(),
                        now));
                continue;
            }
            // 已存在缺口先加锁再更新，避免与制作单预占或释放并发冲突
            planning.lockGap(workspaceId, existing.id());
            Gap locked = planning.findGap(workspaceId, existing.id())
                    .orElseThrow(() -> new ApplicationExceptions.NotFound("缺口不存在"));
            planning.updateGap(locked.synchronizeRun(
                    line.requirementRevisionId(), run.id(), line.missingQuantity(), plan.audience(), now));
        }
        Map<UUID, RequirementSnapshot> snapshotsByRequirement = snapshots.stream()
                .collect(java.util.stream.Collectors.toMap(
                        snapshot -> snapshot.requirement().id(), snapshot -> snapshot, (left, right) -> right));
        for (Gap open : planning.listOpenGaps(workspaceId, plan.id())) {
            // 本次仍缺失的必要需求保持开放，其余开放缺口将缺失量归零以关闭
            if (requiredMissing.contains(open.requirementId())) continue;
            planning.lockGap(workspaceId, open.id());
            Gap locked = planning.findGap(workspaceId, open.id())
                    .orElseThrow(() -> new ApplicationExceptions.NotFound("缺口不存在"));
            UUID revisionId = Optional.ofNullable(snapshotsByRequirement.get(open.requirementId()))
                    .map(snapshot -> snapshot.revision().id())
                    .orElse(locked.requirementRevisionId());
            planning.updateGap(locked.synchronizeRun(revisionId, run.id(), 0, plan.audience(), now));
        }
    }

    /** 组装计划覆盖视图，包含计划、最近批次、需求结果行与缺口列表；批次为空时返回空集合。 */
    private CoverageView coverageView(PreparationPlan plan, CoverageRun run) {
        planning.freezeDeadlines(plan.workspaceId(), plan.id());
        var deadlines = planning.deadlines(plan.workspaceId(), plan.id());
        List<CoverageLine> lines = run == null ? List.of() : planning.listLines(plan.workspaceId(), run.id());
        var metrics = ReadinessMetrics.calculate(run, lines, deadlines, plan.timezone(), OffsetDateTime.now(clock));
        if (run == null) return new CoverageView(plan, null, List.of(), List.of(), true, deadlines, metrics);
        return new CoverageView(
                plan,
                run,
                lines,
                planning.listGaps(plan.workspaceId(), plan.id(), 0, 100),
                isStale(plan, run),
                deadlines,
                metrics);
    }

    /** 报告历史只检查原批次是否仍有效，不重算或改写原指标。调用方先验证计划读取资格。 */
    @Transactional(readOnly = true)
    public boolean outdated(UUID workspaceId, UUID planId, UUID runId) {
        var latest = planning.latestRun(workspaceId, planId);
        return latest.isEmpty()
                || !latest.get().id().equals(runId)
                || isStale(requirePlan(workspaceId, planId), latest.get());
    }

    /** 输入水位、规则、计划修订和随时间失效的渠道回执均参与过时判断，历史结果不覆盖。 */
    private boolean isStale(PreparationPlan plan, CoverageRun run) {
        Object epoch = run.inputWatermark().get("inputEpoch");
        if (!(epoch instanceof Number value)
                || value.longValue() != planning.inputEpoch(plan.workspaceId())
                || run.planRevisionNo() != plan.revisionNo()
                || !RULES_VERSION.equals(run.rulesVersion())
                || !plan.useUntil().isAfter(OffsetDateTime.now(clock))) return true;
        var ready = distribution.readyVersionIds(plan.workspaceId(), plan).stream()
                .map(UUID::toString)
                .sorted()
                .toList();
        return !ready.equals(run.inputWatermark().get("readyVersionIds"));
    }

    /** 后台按空间、计划锁顺序冻结到期结果；缺证据时保持待核验。 */
    @Transactional
    public void freezeDeadlines(UUID workspaceId, UUID planId) {
        workspaces.lockQualification(workspaceId);
        planning.lockPlan(workspaceId, planId);
        planning.freezeDeadlines(workspaceId, planId);
    }

    /** 因需求变更生成计划新修订，刷新更新人与更新时间并递增修订号。 */
    private PreparationPlan revisePlanForRequirement(PreparationPlan plan, UUID actorId, OffsetDateTime now) {
        return plan.revise(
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
                actorId,
                now);
    }

    /** 校验计划处于可修改需求的状态，已结束或已取消时抛出冲突。 */
    private void requireMutablePlan(PreparationPlan plan) {
        if (plan.status() == PlanStatus.ENDED || plan.status() == PlanStatus.CANCELLED) {
            throw new ApplicationExceptions.Conflict("已结束或已取消的计划不能修改需求");
        }
    }

    /** 校验需求截止时间非空且不晚于计划使用开始时间，统一转换为 UTC 比较。 */
    private void ensureDeadlineWithinPlan(PreparationPlan plan, OffsetDateTime deadlineAt) {
        if (deadlineAt == null) throw new ApplicationExceptions.BadRequest("需求截止时间不能为空");
        OffsetDateTime utc = deadlineAt.withOffsetSameInstant(java.time.ZoneOffset.UTC);
        if (utc.isAfter(plan.useFrom())) {
            throw new ApplicationExceptions.BadRequest("需求截止时间不得晚于计划使用开始时间");
        }
    }

    /** 校验指定用户为本空间激活成员，否则抛出参数错误。 */
    private void requireActiveMember(UUID workspaceId, UUID userId, String label) {
        boolean active = workspaces
                .findMembership(workspaceId, userId)
                .filter(WorkspaceMembership::isActive)
                .isPresent();
        if (!active) throw new ApplicationExceptions.BadRequest(label + "必须是本空间有效成员");
    }

    /** 按工作空间与计划标识读取计划，不存在时抛出未找到异常。 */
    private PreparationPlan requirePlan(UUID workspaceId, UUID planId) {
        return planning.findPlan(workspaceId, planId).orElseThrow(() -> new ApplicationExceptions.NotFound("计划不存在"));
    }

    /** 乐观锁版本校验，版本不一致时抛出冲突异常提示刷新重试。 */
    private void requireVersion(long actual, long expected, String label) {
        if (actual != expected) throw new ApplicationExceptions.Conflict(label + "已被修改，请刷新后重试");
    }

    /** 比较幂等重放的计划配置是否与已有计划完全一致。 */
    private boolean samePlanRequest(PreparationPlan existing, PreparationPlan requested) {
        return existing.title().equals(requested.title())
                && existing.purpose().equals(requested.purpose())
                && existing.audience().equals(requested.audience())
                && existing.channel().equals(requested.channel())
                && existing.region().equals(requested.region())
                && existing.timezone().equals(requested.timezone())
                && existing.useFrom().equals(requested.useFrom())
                && existing.useUntil().equals(requested.useUntil())
                && existing.preparationDeadline().equals(requested.preparationDeadline())
                && existing.ownerId().equals(requested.ownerId());
    }

    /** 比较幂等重放的需求修订内容是否与已有修订一致。 */
    private boolean sameRequirementRevision(RequirementRevision existing, RequirementRevision requested) {
        return existing.title().equals(requested.title())
                && existing.typeCode().equals(requested.typeCode())
                && existing.matchFields().equals(requested.matchFields())
                && existing.exclusive() == requested.exclusive()
                && existing.quantity() == requested.quantity()
                && existing.required() == requested.required()
                && existing.deadlineAt().equals(requested.deadlineAt())
                && existing.acceptanceItems().equals(requested.acceptanceItems());
    }
}
