package com.contentaiops.platform.application.asset;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.command.CommandIdempotencyService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.pagination.PageResult;
import com.contentaiops.platform.application.port.out.asset.AssetListFilter;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workspace.ContentScope;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.application.workspace.WorkspaceContext;
import com.contentaiops.platform.domain.asset.Asset;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.command.CommandOperation;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 编排资产用例，集中管理工作空间权限、持久化和审计。 */
@Service
public class AssetApplicationService {
    private final AssetRepository assets;
    private final WorkspaceRepository workspaces;
    private final WorkspaceAccessService access;
    private final AuditService audit;
    private final Clock clock;
    /** 已接入创建命令的持久化幂等回执。 */
    private final CommandIdempotencyService commands;

    /** 创建资产应用服务并注入仓储、权限、审计与时钟依赖。 */
    public AssetApplicationService(
            AssetRepository assets,
            WorkspaceRepository workspaces,
            WorkspaceAccessService access,
            AuditService audit,
            Clock clock,
            CommandIdempotencyService commands) {
        this.assets = assets;
        this.workspaces = workspaces;
        this.access = access;
        this.audit = audit;
        this.clock = clock;
        this.commands = commands;
    }

    /** 列出工作空间内全部资产。 */
    // 成功读取与审计共用一个连接，避免并发读占满连接池后再嵌套借用。
    @Transactional
    public PageResult<Asset> list(UUID workspaceId, PageRequest page, UUID actorId, RequestMetadata request) {
        return list(workspaceId, page, actorId, request, new AssetListFilter(null, null, null));
    }

    /** 目录筛选与普通分页使用完全一致的可见范围和审计动作。 */
    @Transactional
    public PageResult<Asset> list(
            UUID workspaceId, PageRequest page, UUID actorId, RequestMetadata request, AssetListFilter filter) {
        // 校验当前用户具备资产读取权限，不通过时由权限服务记录拒绝审计
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.ASSET_READ, request);
        audit.recordSuccess(
                AuditContext.actor(context.workspaceId(), context.actorId(), request),
                AuditAction.ASSET_LIST,
                "Asset",
                null);
        // 受范围限制的角色只能看到自己可见的资产，运营/发布/查看角色可查看全部
        UUID restrictedActor = ContentScope.restrictedActor(context);
        var personal = filter.personal();
        if (personal != null) {
            if (!actorId.equals(personal.ownerId()) || (personal.folderId() != null && personal.unfiled()))
                throw new ApplicationExceptions.BadRequest("个人目录筛选条件无效");
            if (personal.folderId() != null
                    && assets.folder(workspaceId, actorId, personal.folderId(), false)
                            .isEmpty()) throw new ApplicationExceptions.NotFound("文件夹不存在");
        }
        var library = filter.library();
        if (library != null) {
            if (personal == null) throw new ApplicationExceptions.BadRequest("检索需要当前账号");
            if (library.teamFolderId() != null) {
                if (personal.folderId() != null || personal.unfiled())
                    throw new ApplicationExceptions.BadRequest("请只选择一个目录");
                var tree = assets.teamFolders(workspaceId);
                if (tree.stream()
                        .noneMatch(
                                f -> f.id().equals(library.teamFolderId()) && f.visibleTo(context.membership(), tree)))
                    throw new ApplicationExceptions.NotFound("团队目录不存在或已不可见");
            }
            boolean files = context.membership().allows(WorkspacePermission.FILE_READ);
            if (!files && !library.extension().isEmpty()) throw new ApplicationExceptions.Forbidden("按文件类型查找需要文件读取权限");
            filter = new AssetListFilter(
                    filter.title(),
                    filter.publication(),
                    filter.sort(),
                    personal,
                    new AssetListFilter.Library(
                            library.teamFolderId(),
                            library.keyword(),
                            library.label(),
                            library.extension(),
                            library.view(),
                            files,
                            ContentScope.restrictedReader(context, WorkspacePermission.FILE_READ) != null));
        }
        if (personal != null
                || !filter.title().isEmpty()
                || filter.publication() != null
                || filter.sort() != AssetListFilter.Sort.NEWEST) {
            return PageResult.fromFetched(
                    assets.search(context.workspaceId(), restrictedActor, filter, page.offset(), page.fetchSize()),
                    page);
        }
        return PageResult.fromFetched(
                restrictedActor == null
                        ? assets.findByWorkspace(context.workspaceId(), page.offset(), page.fetchSize())
                        : assets.findVisible(workspaceId, actorId, page.offset(), page.fetchSize()),
                page);
    }

    /** 在工作空间内创建草稿资产。 */
    @Transactional
    public Asset create(UUID workspaceId, String title, UUID actorId, RequestMetadata request) {
        return createDraft(
                lockAndAuthorize(workspaceId, actorId, WorkspacePermission.ASSET_WRITE, request), title, request);
    }

    /** 先拒绝无权请求，等待空间变更提交后再按最新成员资格授权。 */
    private WorkspaceContext lockAndAuthorize(
            UUID workspaceId, UUID actorId, WorkspacePermission permission, RequestMetadata request) {
        access.require(workspaceId, actorId, permission, request);
        workspaces.lockQualification(workspaceId);
        return access.require(workspaceId, actorId, permission, request);
    }

    /** 两种创建入口共用锁内授权结果，首次执行时登记创建人和成功审计。 */
    private Asset createDraft(WorkspaceContext context, String title, RequestMetadata request) {
        Asset asset = Asset.create(context.workspaceId(), title, OffsetDateTime.now(clock));
        Asset saved = assets.create(asset);
        assets.recordCreator(context.workspaceId(), saved.id(), context.actorId());
        audit.recordSuccess(
                AuditContext.actor(context.workspaceId(), context.actorId(), request),
                AuditAction.ASSET_CREATE,
                "Asset",
                saved.id());
        return saved;
    }

    /** 显式重试同一创建命令；先按当前成员授权，再加载原对象，避免回执成为旧权限缓存。 */
    @Transactional
    public Asset create(UUID workspaceId, String title, UUID requestKey, UUID actorId, RequestMetadata request) {
        var context = lockAndAuthorize(workspaceId, actorId, WorkspacePermission.ASSET_WRITE, request);
        UUID id = commands.execute(
                workspaceId,
                actorId,
                CommandOperation.ASSET_CREATE,
                requestKey,
                java.util.Map.of("title", title == null ? "" : title.trim()),
                request,
                () -> createDraft(context, title, request).id());
        if (ContentScope.restrictedWriter(context) != null && !assets.isOwnedBy(workspaceId, id, actorId))
            throw new ApplicationExceptions.NotFound(ErrorMessages.ASSET_NOT_FOUND);
        return assets.findById(workspaceId, id)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.ASSET_NOT_FOUND));
    }

    /** 读取单个资产；查询条件始终携带 workspaceId，防止跨工作空间读取。 */
    // 成功读取与审计共用一个连接，避免并发读占满连接池后再嵌套借用。
    @Transactional
    public Asset get(UUID workspaceId, UUID assetId, UUID actorId, RequestMetadata request) {
        // 校验空间读权限，并对受范围限制的角色隐藏不可见资产
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.ASSET_READ, request);
        if (ContentScope.restrictedActor(context) != null && !assets.isVisibleTo(workspaceId, assetId, actorId)) {
            throw new ApplicationExceptions.NotFound(ErrorMessages.ASSET_NOT_FOUND);
        }
        // 制作单暂存资产仅运营角色或资产归属人可见，避免提前暴露临时素材
        if (assets.isWorkOrderStaging(workspaceId, assetId)
                && !context.membership().roles().contains(WorkspaceRole.OPERATOR)
                && !assets.isOwnedBy(workspaceId, assetId, actorId)) {
            throw new ApplicationExceptions.NotFound(ErrorMessages.ASSET_NOT_FOUND);
        }
        Asset asset = assets.findById(context.workspaceId(), assetId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.ASSET_NOT_FOUND));
        audit.recordSuccess(
                AuditContext.actor(context.workspaceId(), context.actorId(), request),
                AuditAction.ASSET_READ,
                "Asset",
                asset.id());
        return asset;
    }

    /** 只修改普通草稿的标题。受限写入人必须拥有资产，额外的只读角色不扩大可写范围。 */
    @Transactional
    public Asset rename(
            UUID workspaceId, UUID assetId, String title, long expectedVersion, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.ASSET_WRITE, request);
        workspaces.lockQualification(workspaceId);
        access.require(workspaceId, actorId, WorkspacePermission.ASSET_READ, request);
        var context = access.require(workspaceId, actorId, WorkspacePermission.ASSET_WRITE, request);
        if ((ContentScope.restrictedWriter(context) != null && !assets.isOwnedBy(workspaceId, assetId, actorId))
                || assets.isWorkOrderStaging(workspaceId, assetId)) {
            throw new ApplicationExceptions.NotFound(ErrorMessages.ASSET_NOT_FOUND);
        }
        Asset asset = assets.findById(workspaceId, assetId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.ASSET_NOT_FOUND));
        if (asset.lockVersion() != expectedVersion)
            throw new ApplicationExceptions.Conflict(ErrorMessages.ASSET_UPDATE_CONFLICT);
        asset.rename(title, OffsetDateTime.now(clock));
        Asset updated = assets.update(asset);
        audit.recordSuccess(
                AuditContext.actor(workspaceId, actorId, request), AuditAction.ASSET_UPDATE, "Asset", assetId);
        return updated;
    }

    /** 旧入口不具备版本、许可和独立审核证明，在新发布流程接入前拒绝发布。 */
    @Transactional
    public Asset publish(UUID workspaceId, UUID assetId, UUID actorId, RequestMetadata request) {
        // 校验发布权限并确认资产存在，随后记录拒绝审计并返回冲突
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.ASSET_PUBLISH, request);
        Asset asset = assets.findById(context.workspaceId(), assetId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.ASSET_NOT_FOUND));
        audit.recordDenied(
                AuditContext.actor(context.workspaceId(), context.actorId(), request),
                AuditAction.ASSET_PUBLISH,
                "Asset",
                asset.id());
        throw new ApplicationExceptions.Conflict(ErrorMessages.VERSION_PUBLICATION_REQUIRED);
    }

    /** 下架已发布资产。 */
    @Transactional
    public Asset withdraw(UUID workspaceId, UUID assetId, UUID actorId, RequestMetadata request) {
        // 校验下架权限并锁定空间资格变更，避免与发布/许可操作并发冲突
        WorkspaceContext context = lockAndAuthorize(workspaceId, actorId, WorkspacePermission.ASSET_WITHDRAW, request);
        Asset asset = assets.findById(context.workspaceId(), assetId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.ASSET_NOT_FOUND));
        // 执行资产下架状态流转并持久化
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
