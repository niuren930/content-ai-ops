package com.contentaiops.platform.workorder;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.application.port.out.asset.AssetVersionRepository;
import com.contentaiops.platform.application.port.out.file.AssetFileRepository;
import com.contentaiops.platform.application.port.out.file.ContentFileRepository;
import com.contentaiops.platform.application.port.out.file.FileStorage;
import com.contentaiops.platform.application.port.out.planning.PlanningRepository;
import com.contentaiops.platform.application.port.out.workorder.WorkOrderRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workorder.WorkOrderApplicationService;
import com.contentaiops.platform.application.workorder.WorkOrderView;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.application.workspace.WorkspaceContext;
import com.contentaiops.platform.domain.asset.*;
import com.contentaiops.platform.domain.file.*;
import com.contentaiops.platform.domain.planning.*;
import com.contentaiops.platform.domain.workorder.*;
import com.contentaiops.platform.domain.workspace.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class WorkOrderApplicationServiceTest {
    private static final UUID WORKSPACE = UUID.randomUUID();
    private static final UUID OPERATOR = UUID.randomUUID();
    private static final UUID PRODUCER = UUID.randomUUID();
    private static final UUID REVIEWER = UUID.randomUUID();
    private static final UUID PUBLISHER = UUID.randomUUID();
    private static final UUID GAP = UUID.randomUUID();
    private static final UUID PLAN = UUID.randomUUID();
    private static final UUID REQUIREMENT = UUID.randomUUID();
    private static final UUID REVISION = UUID.randomUUID();
    private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 12, 1, 8, 0, 0, 0, ZoneOffset.UTC);

    @Mock
    WorkOrderRepository orders;

    @Mock
    PlanningRepository planning;

    @Mock
    AssetRepository assets;

    @Mock
    AssetVersionRepository versions;

    @Mock
    AssetFileRepository attachments;

    @Mock
    ContentFileRepository files;

    @Mock
    FileStorage storage;

    @Mock
    WorkspaceRepository workspaces;

    @Mock
    WorkspaceAccessService access;

    @Mock
    AuditService audit;

    WorkOrderApplicationService service;
    final RequestMetadata request = new RequestMetadata("request", "trace");

    @BeforeEach
    void setUp() {
        service = new WorkOrderApplicationService(
                orders,
                planning,
                assets,
                versions,
                attachments,
                files,
                storage,
                workspaces,
                access,
                audit,
                Clock.fixed(NOW.toInstant(), ZoneOffset.UTC),
                new com.contentaiops.platform.application.extension.CoverageExtensions(
                        org.mockito.Mockito.mock(
                                com.contentaiops.platform.application.port.out.extension.IndustryRules.class),
                        org.mockito.Mockito.mock(
                                com.contentaiops.platform.application.port.out.extension.ExtensionRepository.class)),
                org.mockito.Mockito.mock(com.contentaiops.platform.application.extension.IndustryQuality.class));
    }

    @Test
    void repeatedCreateWithSameKeyDoesNotReserveGapTwice() {
        context(OPERATOR, WorkspaceRole.OPERATOR, WorkspacePermission.WORK_ORDER_CREATE);
        PreparationPlan plan = activePlan();
        Gap gap = gap(2);
        RequirementSnapshot requirement = requirementSnapshot(plan);
        when(planning.findGap(WORKSPACE, GAP)).thenReturn(Optional.of(gap));
        when(planning.lockGap(WORKSPACE, GAP)).thenReturn(Optional.of(gap));
        when(planning.findPlan(WORKSPACE, PLAN)).thenReturn(Optional.of(plan));
        when(planning.findRun(WORKSPACE, PLAN, gap.latestRunId()))
                .thenReturn(Optional.of(CoverageRun.completed(
                        WORKSPACE,
                        plan,
                        1,
                        "CORE-COVERAGE-4",
                        NOW,
                        Map.of("inputEpoch", 0L),
                        CoverageSummary.empty("NO_REQUIRED_ITEMS"),
                        UUID.randomUUID(),
                        OPERATOR)));
        when(planning.findCurrentSnapshot(WORKSPACE, PLAN, REQUIREMENT)).thenReturn(Optional.of(requirement));
        when(workspaces.findMembership(WORKSPACE, REVIEWER))
                .thenReturn(Optional.of(membership(REVIEWER, "reviewer", WorkspaceRole.REVIEWER)));
        when(assets.create(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(planning.updateGap(any())).thenAnswer(invocation -> invocation.getArgument(0));
        WorkOrder[] created = new WorkOrder[1];
        doAnswer(invocation -> {
                    created[0] = invocation.getArgument(0);
                    return null;
                })
                .when(orders)
                .create(any());
        AtomicInteger lookups = new AtomicInteger();
        UUID key = UUID.randomUUID();
        when(orders.findByRequest(WORKSPACE, OPERATOR, key))
                .thenAnswer(invocation -> lookups.getAndIncrement() == 0 ? Optional.empty() : Optional.of(created[0]));

        WorkOrderView first = service.create(
                WORKSPACE,
                GAP,
                REVISION,
                WorkOrderPath.CREATE,
                "补充产品使用案例",
                "PDF，A4",
                1,
                null,
                REVIEWER,
                NOW.plusDays(2),
                null,
                key,
                OPERATOR,
                request);
        WorkOrderView second = service.create(
                WORKSPACE,
                GAP,
                REVISION,
                WorkOrderPath.CREATE,
                "补充产品使用案例",
                "PDF，A4",
                1,
                null,
                REVIEWER,
                NOW.plusDays(2),
                null,
                key,
                OPERATOR,
                request);

        assertEquals(first.order().id(), second.order().id());
        verify(orders, times(1)).create(any());
        ArgumentCaptor<Gap> updated = ArgumentCaptor.forClass(Gap.class);
        verify(planning, times(1)).updateGap(updated.capture());
        assertEquals(1, updated.getValue().reservedQuantity());
    }

    /** 输入已变时不能直接调用服务端继续占用旧缺口。 */
    @Test
    void staleCoverageCannotReserveAnotherWorkOrder() {
        context(OPERATOR, WorkspaceRole.OPERATOR, WorkspacePermission.WORK_ORDER_CREATE);
        var plan = activePlan();
        var gap = gap(2);
        when(planning.findGap(WORKSPACE, GAP)).thenReturn(Optional.of(gap));
        when(planning.findPlan(WORKSPACE, PLAN)).thenReturn(Optional.of(plan));
        when(planning.findRun(WORKSPACE, PLAN, gap.latestRunId()))
                .thenReturn(Optional.of(CoverageRun.completed(
                        WORKSPACE,
                        plan,
                        1,
                        CoverageCalculator.RULES_VERSION,
                        NOW,
                        Map.of("inputEpoch", 0),
                        CoverageSummary.empty("NO_REQUIRED_ITEMS"),
                        UUID.randomUUID(),
                        OPERATOR)));
        when(planning.inputEpoch(WORKSPACE)).thenReturn(1L);
        var failure = assertThrows(
                ApplicationExceptions.Conflict.class,
                () -> service.create(
                        WORKSPACE,
                        GAP,
                        REVISION,
                        WorkOrderPath.CREATE,
                        "补充资料",
                        "PDF",
                        1,
                        null,
                        REVIEWER,
                        NOW.plusDays(2),
                        null,
                        UUID.randomUUID(),
                        OPERATOR,
                        request));
        assertTrue(failure.getMessage().contains("过时"));
        verify(planning, never()).updateGap(any());
        verify(orders, never()).create(any());
        verifyNoInteractions(assets);
    }

    @Test
    void publishCreatesOneFormalVersionAndConsumesReservation() {
        context(PUBLISHER, WorkspaceRole.PUBLISHER, WorkspacePermission.WORK_ORDER_READ);
        context(PUBLISHER, WorkspaceRole.PUBLISHER, WorkspacePermission.ASSET_PUBLISH);
        SourceLicense license = license();
        WorkOrder approved = approvedOrder();
        UUID fileId = approvedDeliverableFile(approved);
        DeliverableVersion persisted =
                approvedDeliverable(approved.approvedDeliverableId(), approved, fileId, license, "a".repeat(64));
        Gap reserved = gap(1).reserve(1, NOW.plusHours(1));
        ContentFile cleanFile = ContentFile.reconstitute(
                fileId,
                WORKSPACE,
                "case.pdf",
                10,
                "application/pdf",
                "a".repeat(64),
                "workspaces/private/key",
                UploadStatus.UPLOADED,
                SecurityStatus.CLEAN,
                ContentProcessingStatus.NOT_STARTED,
                1,
                NOW,
                NOW,
                0);
        Asset staging = Asset.reconstitute(
                approved.stagingAssetId(), WORKSPACE, approved.title(), AssetStatus.DRAFT, NOW, NOW, 0);
        when(orders.find(WORKSPACE, approved.id())).thenReturn(Optional.of(approved));
        when(orders.findDeliverable(WORKSPACE, approved.id(), persisted.id())).thenReturn(Optional.of(persisted));
        when(files.findById(WORKSPACE, fileId)).thenReturn(Optional.of(cleanFile));
        when(assets.findById(WORKSPACE, staging.id())).thenReturn(Optional.of(staging));
        when(versions.nextNumber(WORKSPACE, staging.id())).thenReturn(1);
        when(versions.create(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(planning.lockGap(WORKSPACE, GAP)).thenReturn(Optional.of(reserved));
        when(planning.updateGap(any())).thenAnswer(invocation -> invocation.getArgument(0));
        WorkOrderView result = service.publish(WORKSPACE, approved.id(), approved.lockVersion(), PUBLISHER, request);

        assertEquals(WorkOrderStatus.PUBLISHED, result.order().status());
        ArgumentCaptor<AssetVersion> version = ArgumentCaptor.forClass(AssetVersion.class);
        verify(versions).create(version.capture());
        assertEquals(VersionStatus.PUBLISHED, version.getValue().status());
        assertEquals(LicenseStatus.VERIFIED, version.getValue().licenseStatus());
        assertEquals(PRODUCER, version.getValue().createdBy());
        assertEquals(REVIEWER, version.getValue().reviewerId());
        assertEquals(1, version.getValue().number());
        verify(files).markImported(WORKSPACE, fileId);
        verify(attachments)
                .createOrGet(argThat(attachment -> attachment.assetId().equals(staging.id())
                        && attachment.fileId().equals(fileId)));
        verify(versions).setCurrent(WORKSPACE, staging.id(), version.getValue().id());
        ArgumentCaptor<Gap> consumed = ArgumentCaptor.forClass(Gap.class);
        verify(planning).updateGap(consumed.capture());
        assertEquals(0, consumed.getValue().reservedQuantity());
        assertEquals(1, consumed.getValue().fulfilledQuantity());
        verify(orders).update(argThat(order -> order.status() == WorkOrderStatus.PUBLISHED));
    }

    @Test
    void publishRejectsDigestMismatchBeforeCreatingVersion() {
        context(PUBLISHER, WorkspaceRole.PUBLISHER, WorkspacePermission.WORK_ORDER_READ);
        context(PUBLISHER, WorkspaceRole.PUBLISHER, WorkspacePermission.ASSET_PUBLISH);
        WorkOrder approved = approvedOrder();
        UUID fileId = approvedDeliverableFile(approved);
        DeliverableVersion persisted =
                approvedDeliverable(approved.approvedDeliverableId(), approved, fileId, license(), "a".repeat(64));
        ContentFile changed = ContentFile.reconstitute(
                fileId,
                WORKSPACE,
                "case.pdf",
                10,
                "application/pdf",
                "c".repeat(64),
                "workspaces/private/key",
                UploadStatus.UPLOADED,
                SecurityStatus.CLEAN,
                ContentProcessingStatus.NOT_STARTED,
                1,
                NOW,
                NOW,
                0);
        when(orders.find(WORKSPACE, approved.id())).thenReturn(Optional.of(approved));
        when(orders.findDeliverable(WORKSPACE, approved.id(), persisted.id())).thenReturn(Optional.of(persisted));
        when(files.findById(WORKSPACE, fileId)).thenReturn(Optional.of(changed));

        assertThrows(
                ApplicationExceptions.Conflict.class,
                () -> service.publish(WORKSPACE, approved.id(), approved.lockVersion(), PUBLISHER, request));
        verify(versions, never()).create(any());
        verify(planning, never()).updateGap(any());
    }

    @Test
    void reviewRejectsAnUndelegatedReviewerBeforeReadingDeliverables() {
        context(REVIEWER, WorkspaceRole.REVIEWER, WorkspacePermission.WORK_ORDER_REVIEW);
        UUID assignedReviewer = UUID.randomUUID();
        WorkOrder created = WorkOrder.create(
                WORKSPACE,
                PLAN,
                REQUIREMENT,
                REVISION,
                UUID.randomUUID(),
                GAP,
                UUID.randomUUID(),
                WorkOrderPath.CREATE,
                "补充产品使用案例",
                "case",
                Map.of(),
                null,
                "PDF，A4",
                1,
                "EXTERNAL",
                "consultants",
                "LOCAL",
                "CN",
                NOW.plusDays(10),
                NOW.plusDays(20),
                PRODUCER,
                assignedReviewer,
                NOW.plusDays(2),
                NOW.plusDays(3),
                List.of("CONTENT_CORRECT", "FORMAT_READABLE"),
                UUID.randomUUID(),
                null,
                OPERATOR,
                NOW);
        WorkOrder inReview =
                created.accept(PRODUCER, NOW.plusHours(1)).submitted(UUID.randomUUID(), PRODUCER, NOW.plusHours(2));
        when(orders.find(WORKSPACE, inReview.id())).thenReturn(Optional.of(inReview));

        assertThrows(
                ApplicationExceptions.Forbidden.class,
                () -> service.review(
                        WORKSPACE,
                        inReview.id(),
                        inReview.currentDeliverableId(),
                        inReview.lockVersion(),
                        true,
                        "试图越权审核",
                        Map.of("CONTENT_CORRECT", ReviewCheck.PASS, "FORMAT_READABLE", ReviewCheck.PASS),
                        REVIEWER,
                        request));

        verify(orders, never()).findDeliverable(any(), any(), any());
        verify(orders, never()).update(any());
        verify(audit)
                .recordDenied(
                        any(),
                        eq(com.contentaiops.platform.domain.audit.AuditAction.DELIVERABLE_REVIEW),
                        eq("WorkOrder"),
                        eq(inReview.id()));
    }

    @Test
    void candidatesUseRepositoryFilteringBeforePaginationAndKeepHasMoreAccurate() {
        context(OPERATOR, WorkspaceRole.OPERATOR, WorkspacePermission.WORK_ORDER_CREATE);
        UUID reviewerOnly = UUID.randomUUID();
        UUID both = UUID.randomUUID();
        when(workspaces.findWorkOrderCandidates(WORKSPACE, 0, 3))
                .thenReturn(List.of(
                        membership(PRODUCER, "producer", WorkspaceRole.PRODUCER),
                        membership(reviewerOnly, "reviewer", WorkspaceRole.REVIEWER),
                        membership(both, "both", WorkspaceRole.PRODUCER, WorkspaceRole.REVIEWER)));

        var page = service.candidates(WORKSPACE, new PageRequest(0, 2), OPERATOR, request);

        assertEquals(2, page.items().size());
        assertTrue(page.hasMore());
        assertTrue(page.items().get(0).canProduce());
        assertFalse(page.items().get(0).canReview());
        assertTrue(page.items().get(1).canReview());
        verify(workspaces).findWorkOrderCandidates(WORKSPACE, 0, 3);
        verify(workspaces, never()).findMembers(any(), anyLong(), anyInt());
    }

    private UUID approvedDeliverableFile(WorkOrder approved) {
        return UUID.fromString("00000000-0000-4000-8000-000000000777");
    }

    private WorkOrder approvedOrder() {
        WorkOrder created = WorkOrder.create(
                WORKSPACE,
                PLAN,
                REQUIREMENT,
                REVISION,
                UUID.randomUUID(),
                GAP,
                UUID.randomUUID(),
                WorkOrderPath.CREATE,
                "补充产品使用案例",
                "case",
                Map.of(),
                null,
                "PDF，A4",
                1,
                "EXTERNAL",
                "consultants",
                "LOCAL",
                "CN",
                NOW.plusDays(10),
                NOW.plusDays(20),
                PRODUCER,
                REVIEWER,
                NOW.plusDays(2),
                NOW.plusDays(3),
                List.of("CONTENT_CORRECT", "FORMAT_READABLE"),
                UUID.fromString("00000000-0000-4000-8000-000000000888"),
                null,
                OPERATOR,
                NOW);
        WorkOrder working = created.accept(PRODUCER, NOW.plusHours(1));
        UUID deliverableId = UUID.fromString("00000000-0000-4000-8000-000000000999");
        WorkOrder submitted = working.submitted(deliverableId, PRODUCER, NOW.plusHours(2));
        return submitted.reviewed(true, REVIEWER, NOW.plusHours(3));
    }

    private DeliverableVersion approvedDeliverable(
            UUID id, WorkOrder approved, UUID fileId, SourceLicense license, String digest) {
        return new DeliverableVersion(
                id,
                WORKSPACE,
                approved.id(),
                1,
                UUID.randomUUID(),
                approved.title(),
                List.of(fileId),
                Map.of(fileId, digest),
                license,
                Map.of("CONTENT_CORRECT", "内容已核对", "FORMAT_READABLE", "版式已核对"),
                "提交说明",
                DeliverableStatus.APPROVED,
                PRODUCER,
                NOW.plusHours(2),
                1);
    }

    private RequirementSnapshot requirementSnapshot(PreparationPlan plan) {
        PlanRequirement requirement = new PlanRequirement(
                REQUIREMENT, WORKSPACE, PLAN, "case", 1, RequirementStatus.ACTIVE, OPERATOR, NOW, OPERATOR, NOW, 0);
        RequirementRevision revision = new RequirementRevision(
                REVISION,
                WORKSPACE,
                REQUIREMENT,
                1,
                "期中案例",
                "case",
                Map.of(),
                false,
                1,
                true,
                NOW.plusDays(2),
                List.of("CONTENT_CORRECT", "FORMAT_READABLE"),
                "首次创建",
                OPERATOR,
                NOW,
                null);
        return new RequirementSnapshot(requirement, revision);
    }

    private PreparationPlan activePlan() {
        PreparationPlan draft = new PreparationPlan(
                PLAN,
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
                OPERATOR,
                PlanStatus.ACTIVE,
                1,
                UUID.randomUUID(),
                OPERATOR,
                NOW,
                OPERATOR,
                NOW,
                1);
        return draft;
    }

    private Gap gap(int missing) {
        return new Gap(
                GAP,
                WORKSPACE,
                PLAN,
                REQUIREMENT,
                REVISION,
                UUID.randomUUID(),
                "case",
                "consultants",
                GapStatus.OPEN,
                1,
                missing,
                0,
                0,
                null,
                null,
                NOW,
                NOW,
                0);
    }

    private void context(UUID actor, WorkspaceRole role, WorkspacePermission permission) {
        when(access.require(WORKSPACE, actor, permission, request))
                .thenReturn(new WorkspaceContext(
                        WORKSPACE, actor, membership(actor, role.name().toLowerCase(Locale.ROOT), role)));
    }

    private WorkspaceMembership membership(UUID userId, String name, WorkspaceRole... roles) {
        return new WorkspaceMembership(WORKSPACE, userId, name, name, Set.of(roles), MembershipStatus.ACTIVE, 0);
    }

    private SourceLicense license() {
        return new SourceLicense(
                "self",
                "教研组",
                "运营团队",
                "自制",
                NOW,
                "REF-1",
                "授权书",
                Set.of("EXTERNAL"),
                Set.of("consultants"),
                Set.of("LOCAL"),
                Set.of("CN"),
                NOW.plusDays(1),
                NOW.plusDays(30));
    }
}
