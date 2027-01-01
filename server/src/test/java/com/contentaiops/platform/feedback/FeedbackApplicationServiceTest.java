package com.contentaiops.platform.feedback;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.feedback.FeedbackApplicationService;
import com.contentaiops.platform.application.planning.PlanningApplicationService;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.application.port.out.asset.AssetVersionRepository;
import com.contentaiops.platform.application.port.out.distribution.DistributionRepository;
import com.contentaiops.platform.application.port.out.feedback.FeedbackRepository;
import com.contentaiops.platform.application.port.out.planning.PlanningRepository;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.application.workspace.WorkspaceContext;
import com.contentaiops.platform.domain.feedback.Feedback;
import com.contentaiops.platform.domain.feedback.FeedbackActionType;
import com.contentaiops.platform.domain.planning.PreparationPlan;
import com.contentaiops.platform.domain.workspace.MembershipStatus;
import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class FeedbackApplicationServiceTest {
    private static final UUID WORKSPACE = UUID.randomUUID();
    private static final UUID ACTOR = UUID.randomUUID();
    private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 12, 1, 8, 0, 0, 0, ZoneOffset.UTC);
    private static final RequestMetadata REQUEST = new RequestMetadata("request-feedback", "trace-feedback");

    @Mock
    FeedbackRepository feedbacks;

    @Mock
    DistributionRepository distribution;

    @Mock
    PlanningApplicationService planning;

    @Mock
    PlanningRepository planRepository;

    @Mock
    AssetRepository assets;

    @Mock
    AssetVersionRepository versions;

    @Mock
    WorkspaceAccessService access;

    @Mock
    AuditService audit;

    FeedbackApplicationService service;

    @BeforeEach
    void setUp() {
        service = new FeedbackApplicationService(
                feedbacks,
                distribution,
                planning,
                planRepository,
                assets,
                versions,
                access,
                audit,
                Clock.fixed(NOW.toInstant(), ZoneOffset.UTC),
                org.mockito.Mockito.mock(
                        com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository.class));
    }

    @Test
    void nextRoundActionCannotMutateAnActivePlan() {
        Feedback feedback = Feedback.create(
                WORKSPACE,
                UUID.randomUUID(),
                UUID.randomUUID(),
                null,
                null,
                "顾问培训使用",
                "需要英文版",
                ACTOR,
                UUID.randomUUID(),
                NOW);
        PreparationPlan activePlan = PreparationPlan.create(
                        WORKSPACE,
                        "进行中的计划",
                        "EXTERNAL",
                        "consultants",
                        "LOCAL",
                        "CN",
                        "UTC",
                        NOW.plusDays(5),
                        NOW.plusDays(10),
                        NOW.plusDays(1),
                        ACTOR,
                        UUID.randomUUID(),
                        ACTOR,
                        NOW)
                .activate(NOW, 1);
        var operator = new WorkspaceContext(
                WORKSPACE,
                ACTOR,
                new WorkspaceMembership(
                        WORKSPACE,
                        ACTOR,
                        "operator",
                        "运营",
                        Set.of(WorkspaceRole.OPERATOR),
                        MembershipStatus.ACTIVE,
                        0L));
        when(access.require(WORKSPACE, ACTOR, WorkspacePermission.FEEDBACK_MANAGE, REQUEST))
                .thenReturn(operator);
        when(access.require(WORKSPACE, ACTOR, WorkspacePermission.PLAN_MANAGE, REQUEST))
                .thenReturn(operator);
        when(feedbacks.find(WORKSPACE, feedback.id())).thenReturn(Optional.of(feedback));
        when(planRepository.findPlan(WORKSPACE, activePlan.id())).thenReturn(Optional.of(activePlan));

        assertThrows(
                ApplicationExceptions.Conflict.class,
                () -> service.act(
                        WORKSPACE,
                        feedback.id(),
                        0L,
                        FeedbackActionType.NEXT_ROUND,
                        "下一轮补充英文版",
                        null,
                        activePlan.id(),
                        "英文案例",
                        "case",
                        java.util.Map.of(),
                        1,
                        NOW.plusDays(2),
                        ACTOR,
                        REQUEST));

        verify(planning, never())
                .createRequirement(
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.anyInt(),
                        org.mockito.ArgumentMatchers.anyBoolean(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any());
        verify(feedbacks, never()).createAction(org.mockito.ArgumentMatchers.any());
    }
}
