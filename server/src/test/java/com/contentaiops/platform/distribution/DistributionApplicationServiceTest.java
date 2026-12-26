package com.contentaiops.platform.distribution;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.distribution.DistributionApplicationService;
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

    DistributionApplicationService service;

    @BeforeEach
    void setUp() {
        service = new DistributionApplicationService(
                distribution,
                planning,
                workspaces,
                assets,
                versions,
                files,
                storage,
                access,
                audit,
                Clock.fixed(NOW.toInstant(), ZoneOffset.UTC));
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
                () -> service.claim(WORKSPACE, release.id(), UUID.randomUUID(), UUID.randomUUID(), ACTOR, REQUEST));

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

        service.invalidateContent(WORKSPACE, item.assetVersionId(), "版本已撤回", ACTOR, REQUEST, NOW);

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

        Set<UUID> readyVersions = service.readyVersionIds(WORKSPACE, plan);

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

        assertTrue(service.readyVersionIds(WORKSPACE, plan).isEmpty());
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
                ApplicationExceptions.Forbidden.class, () -> service.recordView(WORKSPACE, claim.id(), ACTOR, REQUEST));

        assertEquals(ClaimStatus.INVALIDATED, claim.status());
        verify(distribution, never()).appendClaimEvent(any());
        verify(audit)
                .recordDenied(any(), eq(com.contentaiops.platform.domain.audit.AuditAction.CLAIM_ACCESS), any(), any());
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
