package com.contentaiops.platform.application.planning;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.distribution.DistributionApplicationService;
import com.contentaiops.platform.application.error.ApplicationExceptions;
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
    private static final String RULES_VERSION = "CORE-COVERAGE-2";

    private final PlanningRepository planning;
    private final PlanningCandidateRepository candidates;
    private final WorkspaceRepository workspaces;
    private final WorkspaceAccessService access;
    private final AuditService audit;
    private final DistributionApplicationService distribution;
    private final Clock clock;

    public PlanningApplicationService(
            PlanningRepository planning,
            PlanningCandidateRepository candidates,
            WorkspaceRepository workspaces,
            WorkspaceAccessService access,
            AuditService audit,
            DistributionApplicationService distribution,
            Clock clock) {
        this.planning = planning;
        this.candidates = candidates;
        this.workspaces = workspaces;
        this.access = access;
        this.audit = audit;
        this.distribution = distribution;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PageResult<PreparationPlan> listPlans(
            UUID workspaceId, PageRequest page, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.PLAN_READ, request);
        return PageResult.fromFetched(planning.listPlans(workspaceId, page.offset(), page.fetchSize()), page);
    }

    @Transactional(readOnly = true)
    public PreparationPlan getPlan(UUID workspaceId, UUID planId, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.PLAN_READ, request);
        return requirePlan(workspaceId, planId);
    }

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
        PreparationPlan existing =
                planning.findPlanByRequest(workspaceId, actorId, requestKey).orElse(null);
        if (existing != null) {
            if (!samePlanRequest(existing, requested)) {
                throw new ApplicationExceptions.Conflict("同一幂等键不能用于不同的计划配置");
            }
            return existing;
        }
        planning.createPlan(requested);
        audit.recordSuccess(
                AuditContext.actor(workspaceId, actorId, request), AuditAction.PLAN_CREATE, "Plan", requested.id());
        return requested;
    }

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
        access.require(workspaceId, actorId, WorkspacePermission.PLAN_MANAGE, request);
        requireActiveMember(workspaceId, ownerId, "计划负责人");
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
        planning.updatePlan(revised);
        audit.recordSuccess(AuditContext.actor(workspaceId, actorId, request), AuditAction.PLAN_UPDATE, "Plan", planId);
        return revised;
    }

    @Transactional
    public PreparationPlan activatePlan(
            UUID workspaceId, UUID planId, long expectedVersion, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.PLAN_MANAGE, request);
        planning.lockPlan(workspaceId, planId);
        PreparationPlan current = requirePlan(workspaceId, planId);
        requireVersion(current.lockVersion(), expectedVersion, "计划");
        OffsetDateTime now = OffsetDateTime.now(clock);
        PreparationPlan activated = current.activate(now, planning.activeRequirementCount(workspaceId, planId));
        planning.updatePlan(activated);
        audit.recordSuccess(AuditContext.actor(workspaceId, actorId, request), AuditAction.PLAN_UPDATE, "Plan", planId);
        return activated;
    }

    @Transactional(readOnly = true)
    public PageResult<RequirementSnapshot> listRequirements(
            UUID workspaceId, UUID planId, PageRequest page, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.PLAN_READ, request);
        requirePlan(workspaceId, planId);
        List<RequirementSnapshot> all = planning.listSnapshots(workspaceId, planId, false);
        int start = (int) Math.min(page.offset(), all.size());
        int end = Math.min(start + page.fetchSize(), all.size());
        return PageResult.fromFetched(all.subList(start, end), page);
    }

    @Transactional
    public RequirementSnapshot createRequirement(
            UUID workspaceId,
            UUID planId,
            String stableKey,
            String title,
            String typeCode,
            int quantity,
            boolean required,
            OffsetDateTime deadlineAt,
            List<String> acceptanceItems,
            String changeReason,
            UUID actorId,
            RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.PLAN_MANAGE, request);
        planning.lockPlan(workspaceId, planId);
        PreparationPlan plan = requirePlan(workspaceId, planId);
        requireMutablePlan(plan);
        ensureDeadlineWithinPlan(plan, deadlineAt);
        OffsetDateTime now = OffsetDateTime.now(clock);
        RequirementRevision requested = RequirementRevision.create(
                workspaceId,
                UUID.randomUUID(),
                1,
                title,
                typeCode,
                quantity,
                required,
                deadlineAt,
                acceptanceItems,
                changeReason,
                actorId,
                now);
        RequirementSnapshot existing = planning.findRequirementByKey(workspaceId, planId, stableKey)
                .map(requirement -> new RequirementSnapshot(
                        requirement,
                        planning.findCurrentSnapshot(workspaceId, planId, requirement.id())
                                .orElseThrow(() -> new IllegalStateException("需求修订不存在"))
                                .revision()))
                .orElse(null);
        if (existing != null) {
            if (existing.requirement().status() == RequirementStatus.ACTIVE
                    && sameRequirementRevision(existing.revision(), requested)) {
                return existing;
            }
            throw new ApplicationExceptions.Conflict("需求稳定键已存在且配置不同");
        }
        PlanRequirement requirement = PlanRequirement.create(workspaceId, planId, stableKey, actorId, now);
        RequirementRevision revision = RequirementRevision.create(
                workspaceId,
                requirement.id(),
                requirement.currentRevisionNo(),
                title,
                typeCode,
                quantity,
                required,
                deadlineAt,
                acceptanceItems,
                changeReason,
                actorId,
                now);
        planning.createRequirement(requirement, revision);
        planning.updatePlan(revisePlanForRequirement(plan, actorId, now));
        audit.recordSuccess(
                AuditContext.actor(workspaceId, actorId, request),
                AuditAction.REQUIREMENT_WRITE,
                "Requirement",
                requirement.id());
        return new RequirementSnapshot(requirement, revision);
    }

    @Transactional
    public RequirementSnapshot updateRequirement(
            UUID workspaceId,
            UUID planId,
            UUID requirementId,
            long expectedVersion,
            RequirementStatus nextStatus,
            String title,
            String typeCode,
            int quantity,
            boolean required,
            OffsetDateTime deadlineAt,
            List<String> acceptanceItems,
            String changeReason,
            UUID actorId,
            RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.PLAN_MANAGE, request);
        planning.lockPlan(workspaceId, planId);
        PreparationPlan plan = requirePlan(workspaceId, planId);
        requireMutablePlan(plan);
        ensureDeadlineWithinPlan(plan, deadlineAt);
        PlanRequirement current = planning.findRequirement(workspaceId, planId, requirementId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound("需求不存在"));
        requireVersion(current.lockVersion(), expectedVersion, "需求");
        if (plan.status() == PlanStatus.ACTIVE
                && current.status() == RequirementStatus.ACTIVE
                && nextStatus == RequirementStatus.INACTIVE
                && planning.activeRequirementCount(workspaceId, planId) == 1) {
            throw new ApplicationExceptions.Conflict("启用中的计划至少需要保留一项有效需求");
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        PlanRequirement revised = current.revise(nextStatus, actorId, now);
        RequirementRevision revision = RequirementRevision.create(
                workspaceId,
                requirementId,
                revised.currentRevisionNo(),
                title,
                typeCode,
                quantity,
                required,
                deadlineAt,
                acceptanceItems,
                changeReason,
                actorId,
                now);
        planning.reviseRequirement(revised, revision);
        planning.updatePlan(revisePlanForRequirement(plan, actorId, now));
        audit.recordSuccess(
                AuditContext.actor(workspaceId, actorId, request),
                AuditAction.REQUIREMENT_WRITE,
                "Requirement",
                requirementId);
        return new RequirementSnapshot(revised, revision);
    }

    @Transactional
    public CoverageView recalculate(
            UUID workspaceId, UUID planId, UUID requestKey, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.COVERAGE_RUN, request);
        workspaces.lockQualification(workspaceId);
        planning.lockPlan(workspaceId, planId);
        PreparationPlan plan = requirePlan(workspaceId, planId);
        CoverageRun existing =
                planning.findRunByRequest(workspaceId, actorId, requestKey).orElse(null);
        if (existing != null) {
            if (!existing.planId().equals(planId)) {
                throw new ApplicationExceptions.Conflict("同一幂等键不能用于不同计划的覆盖计算");
            }
            return coverageView(plan, existing);
        }
        if (plan.status() != PlanStatus.ACTIVE) {
            throw new ApplicationExceptions.Conflict("计划启用后才能计算覆盖");
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        if (!plan.useUntil().isAfter(now)) {
            throw new ApplicationExceptions.Conflict("计划使用窗口已结束，不能重新计算");
        }
        List<RequirementSnapshot> allSnapshots = planning.listSnapshots(workspaceId, planId, false);
        List<RequirementSnapshot> activeSnapshots = allSnapshots.stream()
                .filter(snapshot -> snapshot.requirement().status() == RequirementStatus.ACTIVE)
                .toList();
        List<CoverageCandidate> candidateList = candidates.list(workspaceId);
        Set<UUID> readyVersionIds = distribution.readyVersionIds(workspaceId, plan);
        CoverageCalculation calculation =
                CoverageCalculator.calculate(plan, allSnapshots, candidateList, readyVersionIds);
        Map<String, Object> watermark = new LinkedHashMap<>();
        watermark.put("planRevisionNo", plan.revisionNo());
        watermark.put(
                "requirementRevisions",
                activeSnapshots.stream()
                        .map(snapshot -> Map.of(
                                "requirementId",
                                snapshot.requirement().id().toString(),
                                "revisionNo",
                                snapshot.revision().revisionNo()))
                        .toList());
        watermark.put("candidateCount", candidateList.size());
        watermark.put("verifiedChannelVersionCount", readyVersionIds.size());
        watermark.put("rulesVersion", RULES_VERSION);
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
        synchronizeGaps(workspaceId, plan, allSnapshots, run, calculation.lines(), now);
        audit.recordSuccess(
                AuditContext.actor(workspaceId, actorId, request), AuditAction.COVERAGE_RUN, "CoverageRun", run.id());
        return coverageView(plan, run);
    }

    @Transactional(readOnly = true)
    public CoverageView latestCoverage(UUID workspaceId, UUID planId, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.PLAN_READ, request);
        PreparationPlan plan = requirePlan(workspaceId, planId);
        CoverageRun run = planning.latestRun(workspaceId, planId).orElse(null);
        return coverageView(plan, run);
    }

    @Transactional(readOnly = true)
    public PageResult<CoverageRun> listRuns(
            UUID workspaceId, UUID planId, PageRequest page, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.PLAN_READ, request);
        requirePlan(workspaceId, planId);
        return PageResult.fromFetched(planning.listRuns(workspaceId, planId, page.offset(), page.fetchSize()), page);
    }

    @Transactional(readOnly = true)
    public PageResult<Gap> listGaps(
            UUID workspaceId, UUID planId, PageRequest page, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.GAP_READ, request);
        requirePlan(workspaceId, planId);
        return PageResult.fromFetched(planning.listGaps(workspaceId, planId, page.offset(), page.fetchSize()), page);
    }

    private void synchronizeGaps(
            UUID workspaceId,
            PreparationPlan plan,
            List<RequirementSnapshot> snapshots,
            CoverageRun run,
            List<CoverageLine> lines,
            OffsetDateTime now) {
        Set<UUID> requiredMissing = new HashSet<>();
        for (CoverageLine line : lines) {
            if (!line.required() || line.missingQuantity() == 0) continue;
            requiredMissing.add(line.requirementId());
            Gap existing = planning.findGap(workspaceId, plan.id(), line.requirementId(), plan.audience())
                    .orElse(null);
            if (existing == null) {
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

    private CoverageView coverageView(PreparationPlan plan, CoverageRun run) {
        if (run == null) return new CoverageView(plan, null, List.of(), List.of());
        return new CoverageView(
                plan,
                run,
                planning.listLines(plan.workspaceId(), run.id()),
                planning.listGaps(plan.workspaceId(), plan.id(), 0, 100));
    }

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

    private void requireMutablePlan(PreparationPlan plan) {
        if (plan.status() == PlanStatus.ENDED || plan.status() == PlanStatus.CANCELLED) {
            throw new ApplicationExceptions.Conflict("已结束或已取消的计划不能修改需求");
        }
    }

    private void ensureDeadlineWithinPlan(PreparationPlan plan, OffsetDateTime deadlineAt) {
        if (deadlineAt == null) throw new ApplicationExceptions.BadRequest("需求截止时间不能为空");
        OffsetDateTime utc = deadlineAt.withOffsetSameInstant(java.time.ZoneOffset.UTC);
        if (utc.isAfter(plan.useFrom())) {
            throw new ApplicationExceptions.BadRequest("需求截止时间不得晚于计划使用开始时间");
        }
    }

    private void requireActiveMember(UUID workspaceId, UUID userId, String label) {
        boolean active = workspaces
                .findMembership(workspaceId, userId)
                .filter(WorkspaceMembership::isActive)
                .isPresent();
        if (!active) throw new ApplicationExceptions.BadRequest(label + "必须是本空间有效成员");
    }

    private PreparationPlan requirePlan(UUID workspaceId, UUID planId) {
        return planning.findPlan(workspaceId, planId).orElseThrow(() -> new ApplicationExceptions.NotFound("计划不存在"));
    }

    private void requireVersion(long actual, long expected, String label) {
        if (actual != expected) throw new ApplicationExceptions.Conflict(label + "已被修改，请刷新后重试");
    }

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

    private boolean sameRequirementRevision(RequirementRevision existing, RequirementRevision requested) {
        return existing.title().equals(requested.title())
                && existing.typeCode().equals(requested.typeCode())
                && existing.quantity() == requested.quantity()
                && existing.required() == requested.required()
                && existing.deadlineAt().equals(requested.deadlineAt())
                && existing.acceptanceItems().equals(requested.acceptanceItems());
    }
}
