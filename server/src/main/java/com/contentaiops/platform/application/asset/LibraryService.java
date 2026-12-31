package com.contentaiops.platform.application.asset;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workspace.ContentScope;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.application.workspace.WorkspaceContext;
import com.contentaiops.platform.domain.asset.TeamFolder;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 团队归类不改变原内容授权，私人收藏和访问按当前身份隔离。 */
@Service
@Transactional
public class LibraryService {
    /** 目录、分类和个人标记持久化端口。 */
    private final AssetRepository assets;
    /** 共享目录变更与受众调整共用空间锁。 */
    private final WorkspaceRepository workspaces;
    /** 读取当前有效权限。 */
    private final WorkspaceAccessService access;
    /** 只记录对象标识，不将标题与组名写入审计。 */
    private final AuditService audit;

    /** 复用资产可见性和审计边界。 */
    public LibraryService(
            AssetRepository assets, WorkspaceRepository workspaces, WorkspaceAccessService access, AuditService audit) {
        this.assets = assets;
        this.workspaces = workspaces;
        this.access = access;
        this.audit = audit;
    }

    /** 限制根目录时，子目录也不能通过标识直接访问。 */
    private List<TeamFolder> visible(WorkspaceContext context) {
        var all = assets.teamFolders(context.workspaceId());
        return all.stream().filter(f -> f.visibleTo(context.membership(), all)).toList();
    }

    /** 读取当前空间的可见目录。 */
    @Transactional(readOnly = true)
    public List<TeamFolder> tree(UUID ws, UUID actor, RequestMetadata request) {
        return visible(access.require(ws, actor, WorkspacePermission.ASSET_READ, request));
    }

    /** 空间级写入者可整理公共目录，受众设置保留给具有成员管理权限的人。 */
    private WorkspaceContext lock(UUID ws, UUID actor, RequestMetadata request) {
        access.require(ws, actor, WorkspacePermission.ASSET_READ, request);
        workspaces.lockMembershipChanges(ws);
        return access.require(ws, actor, WorkspacePermission.ASSET_READ, request);
    }

    /** 统一隐藏其他空间和受限目录。 */
    private TeamFolder find(List<TeamFolder> tree, UUID id) {
        return tree.stream()
                .filter(f -> f.id().equals(id))
                .findFirst()
                .orElseThrow(() -> new ApplicationExceptions.NotFound("团队目录不存在或已不可见"));
    }

    /** 宽范围编辑者只能维护公共树。 */
    private void manage(WorkspaceContext context, List<TeamFolder> tree, TeamFolder item) {
        if (context.membership().allows(WorkspacePermission.WORKSPACE_MANAGE_MEMBERS)) return;
        if (!context.membership().allows(WorkspacePermission.ASSET_WRITE)
                || ContentScope.restrictedWriter(context) != null
                || item.audience() != null
                || (item.parentId() != null && find(tree, item.parentId()).audience() != null))
            throw new ApplicationExceptions.Forbidden("没有管理该团队目录的权限");
    }

    /** 不支持重挂父级，避免越过受众限制或生成环。 */
    public TeamFolder save(
            UUID ws,
            UUID actor,
            UUID id,
            UUID parent,
            String name,
            String audience,
            Long version,
            RequestMetadata request) {
        var context = lock(ws, actor, request);
        var tree = visible(context);
        if ((id == null) != (version == null)) throw new ApplicationExceptions.BadRequest("编辑时必须提供当前版本，新建请省略版本");
        if (id != null) {
            var old = find(tree, id);
            manage(context, tree, old);
            if (old.lockVersion() != version) throw new ApplicationExceptions.Conflict("目录已变化，请刷新重试");
            if (!java.util.Objects.equals(old.parentId(), parent))
                throw new ApplicationExceptions.BadRequest("不允许更换上级目录");
        }
        if (parent != null && find(tree, parent).parentId() != null)
            throw new ApplicationExceptions.BadRequest("团队目录最多两层");
        TeamFolder folder;
        try {
            folder = new TeamFolder(
                    id == null ? UUID.randomUUID() : id, parent, name, audience, id == null ? 0 : version + 1);
        } catch (IllegalArgumentException error) {
            throw new ApplicationExceptions.BadRequest(error.getMessage());
        }
        manage(context, tree, folder);
        assets.saveTeamFolder(ws, folder);
        audit.recordSuccess(
                AuditContext.actor(ws, actor, request),
                id == null ? AuditAction.FOLDER_CREATE : AuditAction.FOLDER_RENAME,
                "TeamFolder",
                folder.id());
        return folder;
    }

    /** 删除时仅解除团队关系。 */
    public void delete(UUID ws, UUID actor, UUID id, long version, RequestMetadata request) {
        var context = lock(ws, actor, request);
        var tree = visible(context);
        manage(context, tree, find(tree, id));
        assets.deleteTeamFolder(ws, id, version);
        audit.recordSuccess(AuditContext.actor(ws, actor, request), AuditAction.FOLDER_DELETE, "TeamFolder", id);
    }

    /** 批次全部校验后才进入写入，不能用个人收藏批量探测其他资产。 */
    private void readable(WorkspaceContext context, List<UUID> ids) {
        if (ids.stream().distinct().count() != ids.size()) throw new ApplicationExceptions.BadRequest("请勿重复选择内容");
        if (assets.countVisible(context.workspaceId(), ContentScope.restrictedActor(context), ids) != ids.size())
            throw new ApplicationExceptions.NotFound("部分内容已不可见");
    }

    /** 读写范围各自取交集，有受派读取权不等于有修改权。 */
    private WorkspaceContext writable(UUID ws, UUID actor, List<UUID> ids, RequestMetadata request) {
        var context = lock(ws, actor, request);
        access.require(ws, actor, WorkspacePermission.ASSET_WRITE, request);
        readable(context, ids);
        if (assets.lockWritable(ws, ContentScope.restrictedWriter(context), ids).size() != ids.size())
            throw new ApplicationExceptions.Forbidden("只能整理有权编辑的内容");
        return context;
    }

    /** 检查源、目标目录，避免通过移出修改不可见的归类。 */
    public void place(UUID ws, UUID actor, UUID folder, boolean remove, List<UUID> ids, RequestMetadata request) {
        if ((folder == null) != remove) throw new ApplicationExceptions.BadRequest("请选择目标目录或明确移出");
        var tree = visible(writable(ws, actor, ids, request));
        if (folder != null) find(tree, folder);
        for (var source : assets.placements(ws, ids)) find(tree, source);
        assets.place(ws, folder, ids);
        audit.recordSuccess(AuditContext.actor(ws, actor, request), AuditAction.FOLDER_ORGANIZE, "TeamFolder", folder);
    }

    /** 标签属于资产层，独立于受审批约束的正式版本。 */
    public void label(UUID ws, UUID actor, List<UUID> ids, String label, boolean remove, RequestMetadata request) {
        writable(ws, actor, ids, request);
        try {
            assets.label(ws, ids, TeamFolder.label(label), remove);
        } catch (IllegalArgumentException error) {
            throw new ApplicationExceptions.BadRequest(error.getMessage());
        }
        audit.recordSuccess(AuditContext.actor(ws, actor, request), AuditAction.ASSET_LABEL, "Asset", null);
    }

    /** 获取一页的标签和收藏。 */
    @Transactional(readOnly = true)
    public List<AssetRepository.Mark> marks(UUID ws, UUID actor, List<UUID> ids, RequestMetadata request) {
        readable(access.require(ws, actor, WorkspacePermission.ASSET_READ, request), ids);
        return assets.marks(ws, actor, ids);
    }

    /** 显式记录访问或切换个人收藏，访问事件已由详情查询审计。 */
    public void bookmark(UUID ws, UUID actor, UUID asset, Boolean favorite, RequestMetadata request) {
        readable(access.require(ws, actor, WorkspacePermission.ASSET_READ, request), List.of(asset));
        assets.bookmark(ws, actor, asset, favorite);
        if (favorite != null)
            audit.recordSuccess(AuditContext.actor(ws, actor, request), AuditAction.ASSET_FAVORITE, "Asset", asset);
    }
}
