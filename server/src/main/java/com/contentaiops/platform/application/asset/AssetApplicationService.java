package com.contentaiops.platform.application.asset;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.pagination.PageResult;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.application.workspace.WorkspaceContext;
import com.contentaiops.platform.domain.asset.Asset;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import java.time.Clock;
import java.time.OffsetDateTime;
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

    /** 创建资产应用服务并注入仓储、权限、审计与时钟依赖。 */
    public AssetApplicationService(
            AssetRepository assets, WorkspaceAccessService access, AuditService audit, Clock clock) {
        this.assets = assets;
        this.access = access;
        this.audit = audit;
        this.clock = clock;
    }

    /** 列出工作空间内全部资产。 */
    @Transactional(readOnly = true)
    public PageResult<Asset> list(UUID workspaceId, PageRequest page, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.ASSET_READ, request);
        audit.recordReadSuccess(
                AuditContext.actor(context.workspaceId(), context.actorId(), request),
                AuditAction.ASSET_LIST,
                "Asset",
                null);
        return PageResult.fromFetched(
                assets.findByWorkspace(context.workspaceId(), page.offset(), page.fetchSize()), page);
    }

    /** 在工作空间内创建草稿资产。 */
    @Transactional
    public Asset create(UUID workspaceId, String title, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.ASSET_WRITE, request);
        Asset asset = Asset.create(context.workspaceId(), title, OffsetDateTime.now(clock));
        Asset saved = assets.create(asset);
        audit.recordSuccess(
                AuditContext.actor(context.workspaceId(), context.actorId(), request),
                AuditAction.ASSET_CREATE,
                "Asset",
                saved.id());
        return saved;
    }

    /** 读取单个资产；查询条件始终携带 workspaceId，防止跨工作空间读取。 */
    @Transactional(readOnly = true)
    public Asset get(UUID workspaceId, UUID assetId, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.ASSET_READ, request);
        Asset asset = assets.findById(context.workspaceId(), assetId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.ASSET_NOT_FOUND));
        audit.recordReadSuccess(
                AuditContext.actor(context.workspaceId(), context.actorId(), request),
                AuditAction.ASSET_READ,
                "Asset",
                asset.id());
        return asset;
    }

    /** 发布草稿资产。 */
    @Transactional
    public Asset publish(UUID workspaceId, UUID assetId, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.ASSET_WRITE, request);
        Asset asset = assets.findById(context.workspaceId(), assetId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.ASSET_NOT_FOUND));
        asset.publish(OffsetDateTime.now(clock));
        Asset saved = assets.update(asset);
        audit.recordSuccess(
                AuditContext.actor(context.workspaceId(), context.actorId(), request),
                AuditAction.ASSET_PUBLISH,
                "Asset",
                saved.id());
        return saved;
    }

    /** 下架已发布资产。 */
    @Transactional
    public Asset withdraw(UUID workspaceId, UUID assetId, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.ASSET_WRITE, request);
        Asset asset = assets.findById(context.workspaceId(), assetId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.ASSET_NOT_FOUND));
        asset.withdraw(OffsetDateTime.now(clock));
        Asset saved = assets.update(asset);
        audit.recordSuccess(
                AuditContext.actor(context.workspaceId(), context.actorId(), request),
                AuditAction.ASSET_WITHDRAW,
                "Asset",
                saved.id());
        return saved;
    }
}
