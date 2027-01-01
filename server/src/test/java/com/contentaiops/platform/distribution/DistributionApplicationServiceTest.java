package com.contentaiops.platform.distribution;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.distribution.ClaimApplicationService;
import com.contentaiops.platform.application.distribution.ReleaseApplicationService;
import com.contentaiops.platform.application.distribution.ReleaseEligibility;
import com.contentaiops.platform.application.distribution.ReleaseInvalidationService;
import com.contentaiops.platform.application.distribution.ReleaseItemCommand;
import com.contentaiops.platform.application.distribution.ReleaseLookup;
import com.contentaiops.platform.application.distribution.ReleaseQueryService;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.application.port.out.asset.AssetVersionRepository;
import com.contentaiops.platform.application.port.out.distribution.DistributionRepository;
import com.contentaiops.platform.application.port.out.file.ContentFileRepository;
import com.contentaiops.platform.application.port.out.file.FileStorage;
import com.contentaiops.platform.application.port.out.planning.PlanningRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.application.workspace.WorkspaceContext;
import com.contentaiops.platform.domain.distribution.ChannelReceipt;
import com.contentaiops.platform.domain.distribution.Claim;
import com.contentaiops.platform.domain.distribution.ClaimStatus;
import com.contentaiops.platform.domain.distribution.ExternalCopyDisposition;
import com.contentaiops.platform.domain.distribution.ExternalCopyStatus;
import com.contentaiops.platform.domain.distribution.ReceiptStatus;
import com.contentaiops.platform.domain.distribution.Release;
import com.contentaiops.platform.domain.distribution.ReleaseItem;
import com.contentaiops.platform.domain.distribution.ReleaseRevision;
import com.contentaiops.platform.domain.planning.PreparationPlan;
import com.contentaiops.platform.domain.workspace.MembershipStatus;
import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** 分发模块的授权、联动失效和渠道就绪回归测试。 */
@ExtendWith(MockitoExtension.class)
class DistributionApplicationServiceTest {
    private static final UUID WORKSPACE = UUID.randomUUID();
    private static final UUID ACTOR = UUID.randomUUID();
    private static final UUID PLAN = UUID.randomUUID();
    private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 12, 1, 8, 0, 0, 0, ZoneOffset.UTC);
    private static final RequestMetadata REQUEST = new RequestMetadata("request-d4", "trace-d4");

    @Mock
    DistributionRepository distribution;

    @Mock
    PlanningRepository planning;

    @Mock
    WorkspaceRepository workspaces;

    @Mock
    AssetRepository assets;

    @Mock
    AssetVersionRepository versions;

    @Mock
    ContentFileRepository files;

    @Mock
    FileStorage storage;

    @Mock
    WorkspaceAccessService access;

    @Mock
    AuditService audit;

    @Mock
    com.contentaiops.platform.application.port.out.planning.PlanningCandidateRepository candidates;

    ReleaseApplicationService releases;
    ClaimApplicationService claims;
    ReleaseInvalidationService invalidations;
    ReleaseQueryService queries;

    /** 清单、查询、领取和失效服务共用仓储与固定时钟。 */
    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(NOW.toInstant(), ZoneOffset.UTC);
        ReleaseLookup lookup = new ReleaseLookup(distribution);
        ReleaseEligibility eligibility = new ReleaseEligibility(
                assets,
                versions,
                files,
                new com.contentaiops.platform.application.extension.CoverageExtensions(
                        org.mockito.Mockito.mock(
                                com.contentaiops.platform.application.port.out.extension.IndustryRules.class),
                        org.mockito.Mockito.mock(
                                com.contentaiops.platform.application.port.out.extension.ExtensionRepository.class)));
        queries = new ReleaseQueryService(
                distribution,
                lookup,
                eligibility,
                access,
                clock,
                planning,
                candidates,
                new com.contentaiops.platform.application.extension.CoverageExtensions(
                        org.mockito.Mockito.mock(
                                com.contentaiops.platform.application.port.out.extension.IndustryRules.class),
                        org.mockito.Mockito.mock(
                                com.contentaiops.platform.application.port.out.extension.ExtensionRepository.class)));
        releases = new ReleaseApplicationService(
                distribution, planning, workspaces, versions, lookup, eligibility, queries, access, audit, clock);
        invalidations = new ReleaseInvalidationService(distribution, workspaces, lookup, queries, access, audit, clock);
        claims = new ClaimApplicationService(
                distribution,
                lookup,
                eligibility,
                versions,
                files,
                storage,
                access,
                audit,
                clock,
                org.springframework.transaction.support.TransactionOperations.withoutTransaction(),
                workspaces);
    }

    /** 同一资产缺失时，创建清单返回资源不存在，既有清单领取返回资格冲突。 */
    @Test
    void missingAssetPreservesCreationAndClaimErrors() {
        PreparationPlan plan = plan().activate(NOW, 1);
        Release release = openRelease();
        ReleaseRevision revision = revision(release, plan.audience());
        ReleaseItem item = item(revision, UUID.randomUUID());
        when(planning.findPlan(WORKSPACE, plan.id())).thenReturn(java.util.Optional.of(plan));
        when(assets.findById(WORKSPACE, item.assetId())).thenReturn(java.util.Optional.empty());
        var command = new ReleaseItemCommand(item.assetId(), item.assetVersionId());
        var missing = assertThrows(
                ApplicationExceptions.NotFound.class,
                () -> releases.create(
                        WORKSPACE,
                        plan.id(),
                        "清单",
                        List.of(command),
                        revision.openFrom(),
                        revision.openUntil(),
                        plan.timezone(),
                        "",
                        UUID.randomUUID(),
                        ACTOR,
                        REQUEST));
        assertEquals("发布清单资产不存在", missing.getMessage());

        when(access.require(WORKSPACE, ACTOR, WorkspacePermission.CLAIM_USE, REQUEST))
                .thenReturn(context(Set.of(WorkspaceRole.CONSUMER), Set.of(plan.audience())));
        when(distribution.findRelease(WORKSPACE, release.id())).thenReturn(java.util.Optional.of(release));
        when(distribution.findRevision(WORKSPACE, release.id(), release.currentRevisionNo()))
                .thenReturn(java.util.Optional.of(revision));
        when(distribution.findItem(WORKSPACE, revision.id(), item.id())).thenReturn(java.util.Optional.of(item));
        var blocked = assertThrows(
                ApplicationExceptions.Conflict.class,
                () -> claims.claim(WORKSPACE, release.id(), item.id(), UUID.randomUUID(), ACTOR, REQUEST));
        assertEquals("当前版本不能领取：资产已撤回或不存在", blocked.getMessage());
        verify(distribution, never()).createRelease(any());
        verify(distribution, never()).createClaim(any());
        verifyNoInteractions(versions, files, storage);
    }

    @Test
    void consumerOutsideReleaseAudienceIsDeniedBeforeAnyClaimIsWritten() {
        when(access.require(WORKSPACE, ACTOR, WorkspacePermission.CLAIM_USE, REQUEST))
                .thenReturn(context(Set.of(WorkspaceRole.CONSUMER, WorkspaceRole.VIEWER), Set.of("internal")));
        when(distribution.findClaimByRequest(eq(WORKSPACE), eq(ACTOR), any(UUID.class)))
                .thenReturn(java.util.Optional.empty());
        Release release = openRelease();
        ReleaseRevision revision = revision(release, "consultants");
        when(distribution.findRelease(WORKSPACE, release.id())).thenReturn(java.util.Optional.of(release));
        when(distribution.findRevision(WORKSPACE, release.id(), release.currentRevisionNo()))
                .thenReturn(java.util.Optional.of(revision));

        assertThrows(
                ApplicationExceptions.Forbidden.class,
                () -> claims.claim(WORKSPACE, release.id(), UUID.randomUUID(), UUID.randomUUID(), ACTOR, REQUEST));

        verify(distribution, never()).createClaim(any());
        verify(distribution).lockRelease(WORKSPACE, release.id());
        verify(audit).recordDenied(any(), any(), eq("Release"), eq(release.id()));
    }

    @Test
    void versionInvalidationBlocksClaimsAndRegistersPendingExternalCopies() {
        Release release = openRelease();
        ReleaseRevision revision = revision(release, "consultants");
        ReleaseItem item = item(revision, UUID.randomUUID());
        ChannelReceipt receipt = ChannelReceipt.create(
                WORKSPACE,
                release.id(),
                revision.id(),
                item.id(),
                item.assetVersionId(),
                "channel-entry-1",
                "https://channel.example/entry/1",
                "现场核验截图",
                ReceiptStatus.VERIFIED,
                ACTOR,
                "",
                UUID.randomUUID(),
                NOW.minusMinutes(10));
        when(distribution.listReleasesContainingVersion(WORKSPACE, item.assetVersionId()))
                .thenReturn(List.of(release));
        when(distribution.findRelease(WORKSPACE, release.id())).thenReturn(java.util.Optional.of(release));
        when(distribution.updateRelease(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(distribution.findRevision(WORKSPACE, release.id(), release.currentRevisionNo()))
                .thenReturn(java.util.Optional.of(revision));
        when(distribution.listReceipts(WORKSPACE, release.id(), revision.id())).thenReturn(List.of(receipt));

        invalidations.invalidateContent(WORKSPACE, item.assetVersionId(), "版本已撤回", ACTOR, REQUEST, NOW);

        verify(workspaces).lockQualification(WORKSPACE);
        verify(distribution).lockRelease(WORKSPACE, release.id());
        verify(distribution).invalidateClaims(WORKSPACE, release.id(), "版本已撤回", NOW);
        ArgumentCaptor<ExternalCopyDisposition> disposition = ArgumentCaptor.forClass(ExternalCopyDisposition.class);
        verify(distribution).createDisposition(disposition.capture());
        assertEquals(
                ExternalCopyStatus.PENDING_DISPOSITION, disposition.getValue().status());
        assertEquals("channel-entry-1", disposition.getValue().targetIdentity());
        assertEquals(item.assetVersionId(), disposition.getValue().assetVersionId());
    }

    @Test
    void coverageReadySetRequiresLatestVerifiedReceiptForEachLockedVersion() {
        PreparationPlan plan = plan();
        Release release = Release.create(WORKSPACE, plan.id(), UUID.randomUUID(), ACTOR, NOW)
                .lock(ACTOR, NOW);
        ReleaseRevision revision = new ReleaseRevision(
                UUID.randomUUID(),
                WORKSPACE,
                release.id(),
                release.currentRevisionNo(),
                "期中资料发布",
                plan.purpose(),
                plan.audience(),
                plan.channel(),
                plan.region(),
                plan.timezone(),
                plan.useFrom(),
                plan.useUntil(),
                NOW.minusHours(1),
                plan.useUntil().minusHours(1),
                "",
                ACTOR,
                NOW);
        ReleaseItem ready = item(revision, UUID.randomUUID());
        ReleaseItem rejected = item(revision, UUID.randomUUID());
        ChannelReceipt verified = receipt(release, revision, ready, ReceiptStatus.VERIFIED);
        ChannelReceipt lastRejected = receipt(release, revision, rejected, ReceiptStatus.REJECTED);
        when(distribution.listReleasesByPlan(WORKSPACE, plan.id())).thenReturn(List.of(release));
        when(distribution.findRevision(WORKSPACE, release.id(), release.currentRevisionNo()))
                .thenReturn(java.util.Optional.of(revision));
        when(distribution.listItems(WORKSPACE, revision.id())).thenReturn(List.of(ready, rejected));
        when(distribution.listReceipts(WORKSPACE, release.id(), revision.id()))
                .thenReturn(List.of(lastRejected, verified));

        Set<UUID> readyVersions = queries.readyVersionIds(WORKSPACE, plan);

        assertEquals(Set.of(ready.assetVersionId()), readyVersions);
    }

    @Test
    void expiredReleaseDoesNotCountAsChannelReady() {
        PreparationPlan plan = plan();
        Release release = Release.create(WORKSPACE, plan.id(), UUID.randomUUID(), ACTOR, NOW)
                .lock(ACTOR, NOW);
        ReleaseRevision revision = new ReleaseRevision(
                UUID.randomUUID(),
                WORKSPACE,
                release.id(),
                release.currentRevisionNo(),
                "过期资料发布",
                plan.purpose(),
                plan.audience(),
                plan.channel(),
                plan.region(),
                plan.timezone(),
                plan.useFrom(),
                plan.useUntil(),
                NOW.minusHours(2),
                NOW.minusHours(1),
                "",
                ACTOR,
                NOW.minusHours(3));
        ReleaseItem item = item(revision, UUID.randomUUID());
        when(distribution.listReleasesByPlan(WORKSPACE, plan.id())).thenReturn(List.of(release));
        when(distribution.findRevision(WORKSPACE, release.id(), release.currentRevisionNo()))
                .thenReturn(java.util.Optional.of(revision));

        assertTrue(queries.readyVersionIds(WORKSPACE, plan).isEmpty());
    }

    @Test
    void invalidatedClaimCannotAppendAnotherViewEvent() {
        Claim claim = Claim.create(
                        WORKSPACE,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "consultants",
                        ACTOR,
                        UUID.randomUUID(),
                        NOW)
                .invalidate("版本已撤回", NOW.plusMinutes(1));
        when(access.require(WORKSPACE, ACTOR, WorkspacePermission.CLAIM_USE, REQUEST))
                .thenReturn(context(Set.of(WorkspaceRole.CONSUMER), Set.of("consultants")));
        when(distribution.findClaim(WORKSPACE, claim.id())).thenReturn(java.util.Optional.of(claim));

        assertThrows(
                ApplicationExceptions.Forbidden.class, () -> claims.recordView(WORKSPACE, claim.id(), ACTOR, REQUEST));

        assertEquals(ClaimStatus.INVALIDATED, claim.status());
        verify(distribution, never()).appendClaimEvent(any());
        verify(audit)
                .recordDenied(any(), eq(com.contentaiops.platform.domain.audit.AuditAction.CLAIM_ACCESS), any(), any());
    }

    /** 清单关闭且修订过期时，查看先拒绝访问，下载先报修订冲突，均不得打开存储。 */
    @Test
    void preservesFailureOrderWhenReleaseIsClosedAndRevisionIsStale() {
        Release release = openRelease().close(ACTOR, NOW.plusHours(1));
        Claim claim = Claim.create(
                WORKSPACE,
                release.id(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                "consultants",
                ACTOR,
                UUID.randomUUID(),
                NOW);
        when(distribution.findClaim(WORKSPACE, claim.id())).thenReturn(java.util.Optional.of(claim));
        when(distribution.findRelease(WORKSPACE, release.id())).thenReturn(java.util.Optional.of(release));
        when(distribution.findRevision(WORKSPACE, release.id(), release.currentRevisionNo()))
                .thenReturn(java.util.Optional.of(revision(release, "consultants")));
        assertEquals(
                "发布清单未开放、已关闭或已失效",
                assertThrows(
                                ApplicationExceptions.Forbidden.class,
                                () -> claims.recordView(WORKSPACE, claim.id(), ACTOR, REQUEST))
                        .getMessage());
        assertEquals(
                "领取对应的发布清单修订已过期",
                assertThrows(
                                ApplicationExceptions.Conflict.class,
                                () -> claims.downloadClaimFile(
                                        WORKSPACE, claim.id(), UUID.randomUUID(), ACTOR, REQUEST))
                        .getMessage());
        verify(audit).recordDenied(any(), any(), eq("Release"), eq(release.id()));
        verifyNoInteractions(storage);
        verify(distribution, never()).appendClaimEvent(any());
    }

    /** 他人的领取即使可读，也不能被代为查看、确认使用或下载。 */
    @Test
    void cannotUseAnotherConsumersClaim() {
        Claim claim = Claim.create(
                WORKSPACE,
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                "consultants",
                UUID.randomUUID(),
                UUID.randomUUID(),
                NOW);
        when(access.require(WORKSPACE, ACTOR, WorkspacePermission.CLAIM_USE, REQUEST))
                .thenReturn(context(Set.of(WorkspaceRole.CONSUMER, WorkspaceRole.VIEWER), Set.of("consultants")));
        when(distribution.findClaim(WORKSPACE, claim.id())).thenReturn(java.util.Optional.of(claim));
        assertThrows(
                ApplicationExceptions.NotFound.class, () -> claims.recordView(WORKSPACE, claim.id(), ACTOR, REQUEST));
        assertThrows(
                ApplicationExceptions.NotFound.class,
                () -> claims.confirmUse(WORKSPACE, claim.id(), "", ACTOR, REQUEST));
        assertThrows(
                ApplicationExceptions.NotFound.class,
                () -> claims.downloadClaimFile(WORKSPACE, claim.id(), UUID.randomUUID(), ACTOR, REQUEST));
        verifyNoInteractions(storage, versions, files);
        verify(distribution, never()).appendClaimEvent(any());
    }

    /** 已领取也必须在取用时复核受众与窗口，失败不得产生使用事件或打开文件。 */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void existingClaimCannotBypassAudienceOrWindow(boolean audienceRevoked) {
        var release = openRelease();
        var original = revision(release, "consultants");
        var revision = audienceRevoked
                ? original
                : new ReleaseRevision(
                        original.id(),
                        WORKSPACE,
                        release.id(),
                        original.revisionNo(),
                        original.title(),
                        original.purpose(),
                        original.audience(),
                        original.channel(),
                        original.region(),
                        original.timezone(),
                        original.useFrom(),
                        original.useUntil(),
                        NOW.minusDays(2),
                        NOW,
                        original.note(),
                        ACTOR,
                        NOW.minusDays(3));
        var claim = Claim.create(
                WORKSPACE,
                release.id(),
                revision.id(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                "consultants",
                ACTOR,
                UUID.randomUUID(),
                NOW.minusDays(1));
        when(access.require(WORKSPACE, ACTOR, WorkspacePermission.CLAIM_USE, REQUEST))
                .thenReturn(context(
                        Set.of(WorkspaceRole.CONSUMER, WorkspaceRole.VIEWER),
                        audienceRevoked ? Set.of() : Set.of("consultants")));
        when(distribution.findClaim(WORKSPACE, claim.id())).thenReturn(java.util.Optional.of(claim));
        when(distribution.findRelease(WORKSPACE, release.id())).thenReturn(java.util.Optional.of(release));
        when(distribution.findRevision(WORKSPACE, release.id(), release.currentRevisionNo()))
                .thenReturn(java.util.Optional.of(revision));
        assertThrows(
                ApplicationExceptions.Forbidden.class,
                () -> claims.downloadClaimFile(WORKSPACE, claim.id(), UUID.randomUUID(), ACTOR, REQUEST));
        assertThrows(
                ApplicationExceptions.Forbidden.class, () -> claims.recordView(WORKSPACE, claim.id(), ACTOR, REQUEST));
        assertThrows(
                ApplicationExceptions.Forbidden.class,
                () -> claims.confirmUse(WORKSPACE, claim.id(), "已使用", ACTOR, REQUEST));
        verifyNoInteractions(storage);
        verify(distribution, never()).appendClaimEvent(any());
    }

    /** 每项回执齐全仍须满足整包必需数量，零内容也不能开放。 */
    @Test
    void openingRejectsMissingRequiredPackage() {
        var release =
                Release.create(WORKSPACE, PLAN, UUID.randomUUID(), ACTOR, NOW).lock(ACTOR, NOW);
        var revision = revision(release, "consultants");
        var plan = plan();
        var req =
                com.contentaiops.platform.domain.planning.PlanRequirement.create(WORKSPACE, PLAN, "guide", ACTOR, NOW);
        var snapshot = new com.contentaiops.platform.domain.planning.RequirementSnapshot(
                req,
                com.contentaiops.platform.domain.planning.RequirementRevision.create(
                        WORKSPACE,
                        req.id(),
                        1,
                        "指南",
                        "guide",
                        java.util.Map.of(),
                        false,
                        2,
                        true,
                        NOW.plusHours(1),
                        List.of("CONTENT_CORRECT"),
                        "首次",
                        ACTOR,
                        NOW));
        when(distribution.findRelease(WORKSPACE, release.id())).thenReturn(java.util.Optional.of(release));
        when(distribution.findRevision(WORKSPACE, release.id(), release.currentRevisionNo()))
                .thenReturn(java.util.Optional.of(revision));
        when(planning.findPlan(WORKSPACE, PLAN)).thenReturn(java.util.Optional.of(plan));
        when(planning.listSnapshots(WORKSPACE, plan.id(), false)).thenReturn(List.of(snapshot));
        var failure = assertThrows(
                ApplicationExceptions.Conflict.class,
                () -> releases.open(WORKSPACE, release.id(), release.lockVersion(), ACTOR, REQUEST));
        assertTrue(failure.getMessage().contains("缺少 2 份"));
        verify(distribution, never()).updateRelease(any());
    }

    private WorkspaceContext context(Set<WorkspaceRole> roles, Set<String> audiences) {
        return new WorkspaceContext(
                WORKSPACE,
                ACTOR,
                new WorkspaceMembership(
                        WORKSPACE, ACTOR, "member", "成员", roles, MembershipStatus.ACTIVE, audiences, 0L));
    }

    private PreparationPlan plan() {
        return PreparationPlan.create(
                WORKSPACE,
                "期中计划",
                "EXTERNAL",
                "consultants",
                "LOCAL",
                "CN",
                "Asia/Shanghai",
                NOW.plusDays(2),
                NOW.plusDays(10),
                NOW.plusDays(1),
                ACTOR,
                UUID.randomUUID(),
                ACTOR,
                NOW);
    }

    private Release openRelease() {
        return Release.create(WORKSPACE, PLAN, UUID.randomUUID(), ACTOR, NOW)
                .lock(ACTOR, NOW.plusMinutes(1))
                .open(ACTOR, NOW.plusMinutes(2));
    }

    private ReleaseRevision revision(Release release, String audience) {
        return new ReleaseRevision(
                UUID.randomUUID(),
                WORKSPACE,
                release.id(),
                release.currentRevisionNo(),
                "发布清单",
                "EXTERNAL",
                audience,
                "LOCAL",
                "CN",
                "Asia/Shanghai",
                NOW.plusDays(1),
                NOW.plusDays(5),
                NOW.minusMinutes(10),
                NOW.plusHours(2),
                "",
                ACTOR,
                NOW.minusMinutes(20));
    }

    private ReleaseItem item(ReleaseRevision revision, UUID versionId) {
        return new ReleaseItem(
                UUID.randomUUID(), WORKSPACE, revision.id(), UUID.randomUUID(), versionId, "复习指南", "guide", NOW);
    }

    private ChannelReceipt receipt(Release release, ReleaseRevision revision, ReleaseItem item, ReceiptStatus status) {
        return ChannelReceipt.create(
                WORKSPACE,
                release.id(),
                revision.id(),
                item.id(),
                item.assetVersionId(),
                "entry-" + item.id(),
                "https://channel.example/" + item.id(),
                "核验证据",
                status,
                ACTOR,
                "",
                UUID.randomUUID(),
                NOW);
    }
}
