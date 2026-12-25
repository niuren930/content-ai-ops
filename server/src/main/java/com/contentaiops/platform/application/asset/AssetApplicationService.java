package com.contentaiops.platform.application.asset;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.domain.asset.Asset;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import com.contentaiops.platform.common.ApiExceptions;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;

/** 编排资产用例，集中管理工作空间权限、持久化和审计。 */
@Service
public class AssetApplicationService {
    private static final Set<WorkspaceRole> READ_ROLES = Set.of(WorkspaceRole.OWNER, WorkspaceRole.ADMIN,
            WorkspaceRole.OPERATOR, WorkspaceRole.PRODUCER, WorkspaceRole.REVIEWER, WorkspaceRole.VIEWER);
    private static final Set<WorkspaceRole> WRITE_ROLES = Set.of(WorkspaceRole.OWNER, WorkspaceRole.ADMIN,
            WorkspaceRole.OPERATOR);

    private final AssetRepository assets;
    private final WorkspaceAccessService access;
    private final AuditService audit;

    public AssetApplicationService(AssetRepository assets, WorkspaceAccessService access, AuditService audit) {
        this.assets = assets;
        this.access = access;
        this.audit = audit;
    }

    public List<Asset> list(UUID workspaceId, UUID actorId) {
        access.require(workspaceId, actorId, READ_ROLES);
        audit.record(workspaceId, actorId, actorId.toString(), "ASSET_LIST", "Asset", null, "SUCCESS");
        return assets.findByWorkspace(workspaceId);
    }

    @Transactional
    public Asset create(UUID workspaceId, String title, UUID actorId) {
        access.require(workspaceId, actorId, WRITE_ROLES);
        Asset asset = assets.create(workspaceId, title.trim(), actorId);
        audit.record(workspaceId, actorId, actorId.toString(), "ASSET_CREATE", "Asset", asset.id(), "SUCCESS");
        return asset;
    }

    public Asset get(UUID workspaceId, UUID assetId, UUID actorId) {
        access.require(workspaceId, actorId, READ_ROLES);
        Asset asset = assets.findById(workspaceId, assetId)
                .orElseThrow(() -> new ApiExceptions.NotFound("Asset not found"));
        audit.record(workspaceId, actorId, actorId.toString(), "ASSET_READ", "Asset", asset.id(), "SUCCESS");
        return asset;
    }
}
