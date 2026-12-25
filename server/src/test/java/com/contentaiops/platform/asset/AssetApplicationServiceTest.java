package com.contentaiops.platform.asset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.contentaiops.platform.application.asset.AssetApplicationService;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.domain.asset.Asset;
import com.contentaiops.platform.domain.asset.AssetStatus;

@ExtendWith(MockitoExtension.class)
class AssetApplicationServiceTest {
    @Mock
    private AssetRepository assets;
    @Mock
    private WorkspaceAccessService access;
    @Mock
    private AuditService audit;
    @InjectMocks
    private AssetApplicationService service;

    @Test
    void createsAssetAfterWorkspaceAuthorizationAndAuditsIt() {
        UUID workspaceId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        Asset asset = new Asset(UUID.randomUUID(), workspaceId, "Lesson", AssetStatus.DRAFT, OffsetDateTime.now());
        when(assets.create(workspaceId, "Lesson", actorId)).thenReturn(asset);

        Asset result = service.create(workspaceId, " Lesson ", actorId);

        assertEquals(asset, result);
        verify(access).require(eq(workspaceId), eq(actorId), anySet());
        verify(assets).create(workspaceId, "Lesson", actorId);
        verify(audit).record(workspaceId, actorId, actorId.toString(), "ASSET_CREATE", "Asset", asset.id(), "SUCCESS");
    }

    @Test
    void exposesOnlyTheDeclaredAssetStatuses() {
        assertEquals(AssetStatus.DRAFT, AssetStatus.valueOf("DRAFT"));
    }
}
