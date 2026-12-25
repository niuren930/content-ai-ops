package com.contentaiops.platform.asset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.contentaiops.platform.application.asset.AssetApplicationService;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.common.ApiExceptions;
import com.contentaiops.platform.domain.asset.Asset;
import com.contentaiops.platform.domain.asset.AssetStatus;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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

    @Mock
    private AssetRepository assets;

    @Mock
    private WorkspaceAccessService access;

    @Mock
    private AuditService audit;

    @InjectMocks
    private AssetApplicationService service;

    private final UUID workspaceId = UUID.randomUUID();
    private final UUID actorId = UUID.randomUUID();

    @BeforeEach
    void useFixedClock() {
        service = new AssetApplicationService(assets, access, audit, CLOCK);
    }

    @Test
    void createRequiresWritePermissionAndAuditsCreatedAsset() {
        Asset saved = Asset.reconstitute(
                UUID.randomUUID(),
                workspaceId,
                "Lesson",
                AssetStatus.DRAFT,
                OffsetDateTime.now(CLOCK),
                OffsetDateTime.now(CLOCK));
        when(assets.save(any(Asset.class))).thenReturn(saved);

        Asset result = service.create(workspaceId, " Lesson ", actorId);

        assertEquals(saved, result);
        verify(access).require(workspaceId, actorId, WorkspacePermission.ASSET_WRITE);
        ArgumentCaptor<Asset> captor = ArgumentCaptor.forClass(Asset.class);
        verify(assets).save(captor.capture());
        assertEquals("Lesson", captor.getValue().title());
        assertEquals(AssetStatus.DRAFT, captor.getValue().status());
        verify(audit)
                .recordSuccess(workspaceId, actorId, actorId.toString(), AuditAction.ASSET_CREATE, "Asset", saved.id());
    }

    @Test
    void publishRejectsAssetOutsideWorkspace() {
        UUID assetId = UUID.randomUUID();
        when(assets.findById(workspaceId, assetId)).thenReturn(Optional.empty());

        assertThrows(ApiExceptions.NotFound.class, () -> service.publish(workspaceId, assetId, actorId));
        verify(access).require(workspaceId, actorId, WorkspacePermission.ASSET_WRITE);
        verify(assets, never()).save(any());
    }

    @Test
    void listRecordsAuditEvent() {
        service.list(workspaceId, actorId);

        verify(access).require(workspaceId, actorId, WorkspacePermission.ASSET_READ);
        verify(audit)
                .recordSuccess(eq(workspaceId), eq(actorId), any(), eq(AuditAction.ASSET_LIST), eq("Asset"), eq(null));
    }
}
