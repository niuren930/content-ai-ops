package com.contentaiops.platform.planning;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.distribution.ReleaseQueryService;
import com.contentaiops.platform.application.planning.PlanningApplicationService;
import com.contentaiops.platform.application.port.out.planning.PlanningCandidateRepository;
import com.contentaiops.platform.application.port.out.planning.PlanningRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.application.workspace.WorkspaceContext;
import com.contentaiops.platform.domain.planning.*;
import com.contentaiops.platform.domain.workspace.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PlanningApplicationServiceTest {
    private static final UUID WORKSPACE = UUID.randomUUID();
    private static final UUID ACTOR = UUID.randomUUID();
    private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 12, 1, 8, 0, 0, 0, ZoneOffset.UTC);

    @Mock
    PlanningRepository planning;

    @Mock
    PlanningCandidateRepository candidates;

    @Mock
    WorkspaceRepository workspaces;

    @Mock
    WorkspaceAccessService access;

    @Mock
    AuditService audit;

    @Mock
    ReleaseQueryService distribution;

    PlanningApplicationService service;
    final RequestMetadata request = new RequestMetadata("request", "trace");

    @BeforeEach
    void setUp() {
        service = new PlanningApplicationService(
                planning,
                candidates,
                workspaces,
                access,
                audit,
                distribution,
                Clock.fixed(NOW.toInstant(), ZoneOffset.UTC),
                new com.contentaiops.platform.application.extension.CoverageExtensions(
                        org.mockito.Mockito.mock(
                                com.contentaiops.platform.application.port.out.extension.IndustryRules.class),
                        org.mockito.Mockito.mock(
                                com.contentaiops.platform.application.port.out.extension.ExtensionRepository.class)));
    }

    private WorkspaceContext coverageContext() {
        return new WorkspaceContext(
                WORKSPACE,
                ACTOR,
                new WorkspaceMembership(
                        WORKSPACE,
                        ACTOR,
                        "operator",
                        "运营",
                        Set.of(WorkspaceRole.OPERATOR),
                        MembershipStatus.ACTIVE,
                        0));
    }

    private void stubCoverageAccess() {
        when(access.require(WORKSPACE, ACTOR, WorkspacePermission.COVERAGE_RUN, request))
                .thenReturn(coverageContext());
    }

    @Test
    void recalculateCreatesImmutableRunAndMissingGap() {
        stubCoverageAccess();
        PreparationPlan plan = activePlan();
        RequirementSnapshot requirement = requirement(plan);
        when(planning.findPlan(WORKSPACE, plan.id())).thenReturn(Optional.of(plan));
        when(planning.findRunByRequest(WORKSPACE, ACTOR, requestKey())).thenReturn(Optional.empty());
        when(planning.listSnapshots(WORKSPACE, plan.id(), false)).thenReturn(List.of(requirement));
        when(candidates.list(WORKSPACE)).thenReturn(List.of());
        when(planning.nextRunNumber(WORKSPACE, plan.id())).thenReturn(2);
        when(planning.findGap(WORKSPACE, plan.id(), requirement.requirement().id(), plan.audience()))
                .thenReturn(Optional.empty());
        when(planning.listLines(eq(WORKSPACE), any(UUID.class))).thenReturn(List.of());
        when(planning.listGaps(WORKSPACE, plan.id(), 0, 100)).thenReturn(List.of());

        service.recalculate(WORKSPACE, plan.id(), requestKey(), ACTOR, request);

        ArgumentCaptor<CoverageRun> run = ArgumentCaptor.forClass(CoverageRun.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<CoverageLine>> lines = ArgumentCaptor.forClass(List.class);
        verify(planning).createRun(run.capture(), lines.capture());
        assertEquals(2, run.getValue().runNumber());
        assertEquals(plan.revisionNo(), run.getValue().planRevisionNo());
        assertEquals("CORE-COVERAGE-4", run.getValue().rulesVersion());
        assertEquals("READY", run.getValue().channelReadinessStatus());
        assertEquals(1, run.getValue().summary().missingQuantity());
        assertEquals(1, lines.getValue().get(0).missingQuantity());
        ArgumentCaptor<Gap> gap = ArgumentCaptor.forClass(Gap.class);
        verify(planning).createGap(gap.capture());
        assertEquals(1, gap.getValue().missingQuantity());
        assertEquals("guide", gap.getValue().stableKey());
        verify(workspaces).lockQualification(WORKSPACE);
        verify(audit)
                .recordSuccess(
                        any(), eq(com.contentaiops.platform.domain.audit.AuditAction.COVERAGE_RUN), anyString(), any());
    }

    @Test
    void recalculateClosesAnExistingGapWhenRequirementBecomesOptional() {
        stubCoverageAccess();
        PreparationPlan plan = activePlan();
        RequirementSnapshot optional = requirement(plan, false);
        Gap openGap = Gap.createForRun(
                WORKSPACE,
                plan.id(),
                optional.requirement().id(),
                optional.revision().id(),
                UUID.randomUUID(),
                "guide",
                plan.audience(),
                1,
                NOW);
        when(planning.findPlan(WORKSPACE, plan.id())).thenReturn(Optional.of(plan));
        when(planning.findRunByRequest(WORKSPACE, ACTOR, requestKey())).thenReturn(Optional.empty());
        when(planning.listSnapshots(WORKSPACE, plan.id(), false)).thenReturn(List.of(optional));
        when(candidates.list(WORKSPACE)).thenReturn(List.of());
        when(planning.nextRunNumber(WORKSPACE, plan.id())).thenReturn(2);
        when(planning.listOpenGaps(WORKSPACE, plan.id())).thenReturn(List.of(openGap));
        when(planning.lockGap(WORKSPACE, openGap.id())).thenReturn(Optional.of(openGap));
        when(planning.findGap(WORKSPACE, openGap.id())).thenReturn(Optional.of(openGap));
        when(planning.updateGap(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(planning.listLines(eq(WORKSPACE), any(UUID.class))).thenReturn(List.of());
        when(planning.listGaps(WORKSPACE, plan.id(), 0, 100)).thenReturn(List.of());

        service.recalculate(WORKSPACE, plan.id(), requestKey(), ACTOR, request);

        ArgumentCaptor<Gap> closed = ArgumentCaptor.forClass(Gap.class);
        verify(planning).updateGap(closed.capture());
        assertEquals(GapStatus.CLOSED, closed.getValue().status());
        assertEquals(0, closed.getValue().missingQuantity());
    }

    @Test
    void repeatedRecalculateKeyReturnsExistingRunWithoutRecomputing() {
        stubCoverageAccess();
        PreparationPlan plan = activePlan();
        CoverageRun existing = CoverageRun.completed(
                WORKSPACE,
                plan,
                1,
                "CORE-COVERAGE-1",
                NOW,
                Map.of("candidateCount", 1),
                new CoverageSummary(1, 1, 1, 1, 1, 0, 0, true, null),
                requestKey(),
                ACTOR);
        when(planning.findPlan(WORKSPACE, plan.id())).thenReturn(Optional.of(plan));
        when(planning.findRunByRequest(WORKSPACE, ACTOR, requestKey())).thenReturn(Optional.of(existing));
        when(planning.listLines(WORKSPACE, existing.id())).thenReturn(List.of());
        when(planning.listGaps(WORKSPACE, plan.id(), 0, 100)).thenReturn(List.of());

        var view = service.recalculate(WORKSPACE, plan.id(), requestKey(), ACTOR, request);

        assertEquals(existing.id(), view.run().id());
        verify(candidates, never()).list(any());
        verify(planning, never()).createRun(any(), any());
    }

    @Test
    void updatingRequirementAppendsRevisionAndOnlyAdvancesPlanRevision() {
        WorkspaceContext context = coverageContext();
        when(access.require(WORKSPACE, ACTOR, WorkspacePermission.PLAN_MANAGE, request))
                .thenReturn(context);
        PreparationPlan plan = PreparationPlan.create(
                WORKSPACE,
                "期中复习资料准备",
                "EXTERNAL",
                "consultants",
                "LOCAL",
                "CN",
                "Asia/Shanghai",
                NOW.plusDays(10),
                NOW.plusDays(20),
                NOW.plusDays(3),
                ACTOR,
                UUID.randomUUID(),
                ACTOR,
                NOW);
        PlanRequirement requirement = new PlanRequirement(
                UUID.randomUUID(),
                WORKSPACE,
                plan.id(),
                "guide",
                1,
                RequirementStatus.ACTIVE,
                ACTOR,
                NOW,
                ACTOR,
                NOW,
                0);
        when(planning.findPlan(WORKSPACE, plan.id())).thenReturn(Optional.of(plan));
        when(planning.findRequirement(WORKSPACE, plan.id(), requirement.id())).thenReturn(Optional.of(requirement));

        RequirementSnapshot result = service.updateRequirement(
                WORKSPACE,
                plan.id(),
                requirement.id(),
                0,
                RequirementStatus.ACTIVE,
                "修订后的指南",
                "guide",
                Map.of("年级", "六年级"),
                true,
                null,
                3,
                true,
                NOW.plusDays(5),
                List.of("CONTENT_CORRECT", "FORMAT_READABLE"),
                "提高目标数量",
                ACTOR,
                request);

        assertEquals(2, result.requirement().currentRevisionNo());
        assertEquals(2, result.revision().revisionNo());
        assertEquals(3, result.revision().quantity());
        assertEquals(Map.of("年级", "六年级"), result.revision().matchFields());
        assertTrue(result.revision().exclusive());
        ArgumentCaptor<PlanRequirement> requirementCaptor = ArgumentCaptor.forClass(PlanRequirement.class);
        ArgumentCaptor<RequirementRevision> revisionCaptor = ArgumentCaptor.forClass(RequirementRevision.class);
        verify(planning).reviseRequirement(requirementCaptor.capture(), revisionCaptor.capture());
        assertEquals(
                requirement.currentRevisionNo() + 1,
                requirementCaptor.getValue().currentRevisionNo());
        assertEquals("提高目标数量", revisionCaptor.getValue().changeReason());
        ArgumentCaptor<PreparationPlan> planCaptor = ArgumentCaptor.forClass(PreparationPlan.class);
        verify(planning).updatePlan(planCaptor.capture());
        assertEquals(plan.revisionNo() + 1, planCaptor.getValue().revisionNo());
        assertEquals(plan.lockVersion() + 1, planCaptor.getValue().lockVersion());
    }

    private static UUID requestKey() {
        return UUID.fromString("00000000-0000-4000-8000-000000000901");
    }

    private static PreparationPlan activePlan() {
        PreparationPlan draft = PreparationPlan.create(
                WORKSPACE,
                "期中复习资料准备",
                "EXTERNAL",
                "consultants",
                "LOCAL",
                "CN",
                "Asia/Shanghai",
                NOW.plusDays(10),
                NOW.plusDays(20),
                NOW.plusDays(3),
                ACTOR,
                UUID.randomUUID(),
                ACTOR,
                NOW);
        return draft.activate(NOW, 1);
    }

    private static RequirementSnapshot requirement(PreparationPlan plan) {
        return requirement(plan, true);
    }

    private static RequirementSnapshot requirement(PreparationPlan plan, boolean required) {
        PlanRequirement requirement = PlanRequirement.create(WORKSPACE, plan.id(), "guide", ACTOR, NOW);
        RequirementRevision revision = RequirementRevision.create(
                WORKSPACE,
                requirement.id(),
                1,
                "期中复习指南",
                "guide",
                Map.of(),
                false,
                1,
                required,
                NOW.plusDays(5),
                List.of("CONTENT_CORRECT"),
                "首次创建",
                ACTOR,
                NOW);
        return new RequirementSnapshot(requirement, revision);
    }
}
