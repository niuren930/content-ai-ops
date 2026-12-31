package com.contentaiops.platform.asset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.contentaiops.platform.application.asset.AssetApplicationService;
import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.port.out.asset.AssetListFilter;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.application.workspace.WorkspaceContext;
import com.contentaiops.platform.domain.asset.Asset;
import com.contentaiops.platform.domain.asset.AssetStatus;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.workspace.MembershipStatus;
import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AssetApplicationServiceTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private static final RequestMetadata REQUEST = new RequestMetadata("request-1", "trace-1");

    @Mock
    private AssetRepository assets;

    @Mock
    private WorkspaceRepository workspaces;

    @Mock
    private WorkspaceAccessService access;

    @Mock
    private AuditService audit;

    @InjectMocks
    private AssetApplicationService service;

    private final UUID workspaceId = UUID.randomUUID();
    private final UUID actorId = UUID.randomUUID();
    private final WorkspaceContext workspaceContext = new WorkspaceContext(
            workspaceId,
            actorId,
            new WorkspaceMembership(
                    workspaceId, actorId, "actor", "Actor", WorkspaceRole.OPERATOR, MembershipStatus.ACTIVE));

    @BeforeEach
    void useFixedClock() {
        service = new AssetApplicationService(
                assets,
                workspaces,
                access,
                audit,
                CLOCK,
                org.mockito.Mockito.mock(
                        com.contentaiops.platform.application.command.CommandIdempotencyService.class));
    }

    @Test
    void createRequiresWritePermissionAndAuditsCreatedAsset() {
        Asset saved = Asset.reconstitute(
                UUID.randomUUID(),
                workspaceId,
                "Lesson",
                AssetStatus.DRAFT,
                OffsetDateTime.now(CLOCK),
                OffsetDateTime.now(CLOCK),
                0L);
        when(assets.create(any(Asset.class))).thenReturn(saved);
        when(access.require(workspaceId, actorId, WorkspacePermission.ASSET_WRITE, REQUEST))
                .thenReturn(workspaceContext);

        Asset result = service.create(workspaceId, " Lesson ", actorId, REQUEST);

        assertEquals(saved, result);
        var order = org.mockito.Mockito.inOrder(access, workspaces, assets);
        order.verify(access).require(workspaceId, actorId, WorkspacePermission.ASSET_WRITE, REQUEST);
        order.verify(workspaces).lockQualification(workspaceId);
        order.verify(access).require(workspaceId, actorId, WorkspacePermission.ASSET_WRITE, REQUEST);
        ArgumentCaptor<Asset> captor = ArgumentCaptor.forClass(Asset.class);
        order.verify(assets).create(captor.capture());
        assertEquals("Lesson", captor.getValue().title());
        assertEquals(AssetStatus.DRAFT, captor.getValue().status());
        verify(audit)
                .recordSuccess(
                        AuditContext.actor(workspaceId, actorId, REQUEST),
                        AuditAction.ASSET_CREATE,
                        "Asset",
                        saved.id());
    }

    @Test
    void publishRejectsAssetOutsideWorkspace() {
        UUID assetId = UUID.randomUUID();
        when(assets.findById(workspaceId, assetId)).thenReturn(Optional.empty());
        when(access.require(workspaceId, actorId, WorkspacePermission.ASSET_PUBLISH, REQUEST))
                .thenReturn(workspaceContext);

        assertThrows(
                ApplicationExceptions.NotFound.class, () -> service.publish(workspaceId, assetId, actorId, REQUEST));
        verify(access).require(workspaceId, actorId, WorkspacePermission.ASSET_PUBLISH, REQUEST);
        verify(assets, never()).update(any());
    }

    @Test
    void legacyPublishCannotApproveAnUnreviewedAssetEvenWithPublisherPermission() {
        Asset draft = Asset.create(workspaceId, "Unreviewed", OffsetDateTime.now(CLOCK));
        when(access.require(workspaceId, actorId, WorkspacePermission.ASSET_PUBLISH, REQUEST))
                .thenReturn(workspaceContext);
        when(assets.findById(workspaceId, draft.id())).thenReturn(Optional.of(draft));
        var failure = assertThrows(
                ApplicationExceptions.Conflict.class, () -> service.publish(workspaceId, draft.id(), actorId, REQUEST));
        assertEquals(ErrorMessages.VERSION_PUBLICATION_REQUIRED, failure.getMessage());
        assertEquals(AssetStatus.DRAFT, draft.status());
        verify(assets, never()).update(any());
        verify(audit)
                .recordDenied(
                        AuditContext.actor(workspaceId, actorId, REQUEST),
                        AuditAction.ASSET_PUBLISH,
                        "Asset",
                        draft.id());
    }

    /** 下架等待空间锁时撤权，不能继续读取或变更资产。 */
    @Test
    void withdrawRechecksPermissionAfterQualificationLock() {
        UUID assetId = UUID.randomUUID();
        when(access.require(workspaceId, actorId, WorkspacePermission.ASSET_WITHDRAW, REQUEST))
                .thenReturn(workspaceContext)
                .thenThrow(new ApplicationExceptions.Forbidden(ErrorMessages.ROLE_FORBIDDEN));
        assertThrows(
                ApplicationExceptions.Forbidden.class, () -> service.withdraw(workspaceId, assetId, actorId, REQUEST));
        var order = org.mockito.Mockito.inOrder(access, workspaces);
        order.verify(access).require(workspaceId, actorId, WorkspacePermission.ASSET_WITHDRAW, REQUEST);
        order.verify(workspaces).lockQualification(workspaceId);
        order.verify(access).require(workspaceId, actorId, WorkspacePermission.ASSET_WITHDRAW, REQUEST);
        org.mockito.Mockito.verifyNoInteractions(assets);
    }

    @Test
    void listRecordsAuditEvent() {
        when(assets.findByWorkspace(workspaceId, 0L, 21)).thenReturn(List.of());
        when(access.require(workspaceId, actorId, WorkspacePermission.ASSET_READ, REQUEST))
                .thenReturn(workspaceContext);

        service.list(workspaceId, new PageRequest(0, 20), actorId, REQUEST);

        verify(access).require(workspaceId, actorId, WorkspacePermission.ASSET_READ, REQUEST);
        verify(assets).findByWorkspace(workspaceId, 0L, 21);
        verify(audit)
                .recordSuccess(
                        AuditContext.actor(workspaceId, actorId, REQUEST), AuditAction.ASSET_LIST, "Asset", null);
    }

    /** 带筛选的翻页不能放宽制作成员的范围，也必须记录读取审计。 */
    @Test
    void searchRetainsActorAndAudit() {
        var producer = new WorkspaceMembership(
                workspaceId, actorId, "producer", "制作", WorkspaceRole.PRODUCER, MembershipStatus.ACTIVE);
        when(access.require(workspaceId, actorId, WorkspacePermission.ASSET_READ, REQUEST))
                .thenReturn(new WorkspaceContext(workspaceId, actorId, producer));
        var filter = new AssetListFilter("  手册  ", AssetListFilter.Publication.PENDING, AssetListFilter.Sort.TITLE);
        service.list(workspaceId, new PageRequest(1, 12), actorId, REQUEST, filter);
        assertEquals("手册", filter.title());
        verify(assets).search(workspaceId, actorId, filter, 12L, 13);
        verify(audit)
                .recordSuccess(
                        AuditContext.actor(workspaceId, actorId, REQUEST), AuditAction.ASSET_LIST, "Asset", null);
    }

    @Test
    void publisherCannotReadAnUnpublishedStagingAssetById() {
        UUID stagingAssetId = UUID.randomUUID();
        WorkspaceMembership publisher = new WorkspaceMembership(
                workspaceId, actorId, "publisher", "Publisher", WorkspaceRole.PUBLISHER, MembershipStatus.ACTIVE);
        when(access.require(workspaceId, actorId, WorkspacePermission.ASSET_READ, REQUEST))
                .thenReturn(new WorkspaceContext(workspaceId, actorId, publisher));
        when(assets.isWorkOrderStaging(workspaceId, stagingAssetId)).thenReturn(true);
        when(assets.isOwnedBy(workspaceId, stagingAssetId, actorId)).thenReturn(false);

        assertThrows(
                ApplicationExceptions.NotFound.class, () -> service.get(workspaceId, stagingAssetId, actorId, REQUEST));
        verify(assets, never()).findById(workspaceId, stagingAssetId);
        verify(audit, never()).recordReadSuccess(any(), any(), any(), any());
        verify(audit, never()).recordSuccess(any(), any(), any(), any());
    }
}
