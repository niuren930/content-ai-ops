package com.contentaiops.platform.application.asset;

import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.common.ApiExceptions;
import com.contentaiops.platform.domain.asset.Asset;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 编排资产用例，集中管理工作空间权限、持久化和审计。 */
@Service
public class AssetApplicationService {
    private final AssetRepository assets;
    private final WorkspaceAccessService access;
    private final AuditService audit;
    private final Clock clock;

    public AssetApplicationService(
            AssetRepository assets, WorkspaceAccessService access, AuditService audit, Clock clock) {
        this.assets = assets;
        this.access = access;
        this.audit = audit;
        this.clock = clock;
    }

    /** 列出工作空间内全部资产。 */
    @Transactional(readOnly = true)
    public List<Asset> list(UUID workspaceId, UUID actorId) {
        access.require(workspaceId, actorId, WorkspacePermission.ASSET_READ);
        audit.recordSuccess(workspaceId, actorId, actorId.toString(), AuditAction.ASSET_LIST, "Asset", null);
        return assets.findByWorkspace(workspaceId);
    }

    /** 在工作空间内创建草稿资产。 */
    @Transactional
    public Asset create(UUID workspaceId, String title, UUID actorId) {
        access.require(workspaceId, actorId, WorkspacePermission.ASSET_WRITE);
        Asset asset = Asset.create(workspaceId, title, OffsetDateTime.now(clock));
        Asset saved = assets.save(asset);
        audit.recordSuccess(workspaceId, actorId, actorId.toString(), AuditAction.ASSET_CREATE, "Asset", saved.id());
        return saved;
    }

    /** 读取单个资产；查询条件始终携带 workspaceId，防止跨工作空间读取。 */
    @Transactional(readOnly = true)
    public Asset get(UUID workspaceId, UUID assetId, UUID actorId) {
        access.require(workspaceId, actorId, WorkspacePermission.ASSET_READ);
        Asset asset =
                assets.findById(workspaceId, assetId).orElseThrow(() -> new ApiExceptions.NotFound("Asset not found"));
        audit.recordSuccess(workspaceId, actorId, actorId.toString(), AuditAction.ASSET_READ, "Asset", asset.id());
        return asset;
    }

    /** 发布草稿资产。 */
    @Transactional
    public Asset publish(UUID workspaceId, UUID assetId, UUID actorId) {
        access.require(workspaceId, actorId, WorkspacePermission.ASSET_WRITE);
        Asset asset =
                assets.findById(workspaceId, assetId).orElseThrow(() -> new ApiExceptions.NotFound("Asset not found"));
        asset.publish();
        Asset saved = assets.save(asset);
        audit.recordSuccess(workspaceId, actorId, actorId.toString(), AuditAction.ASSET_UPDATE, "Asset", saved.id());
        return saved;
    }

    /** 下架已发布资产。 */
    @Transactional
    public Asset withdraw(UUID workspaceId, UUID assetId, UUID actorId) {
        access.require(workspaceId, actorId, WorkspacePermission.ASSET_WRITE);
        Asset asset =
                assets.findById(workspaceId, assetId).orElseThrow(() -> new ApiExceptions.NotFound("Asset not found"));
        asset.withdraw();
        Asset saved = assets.save(asset);
        audit.recordSuccess(workspaceId, actorId, actorId.toString(), AuditAction.ASSET_UPDATE, "Asset", saved.id());
        return saved;
    }
}
