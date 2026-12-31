package com.contentaiops.platform.application.asset;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.application.workspace.ContentScope;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.domain.asset.AssetFolder;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 个人整理只需资产读取权，任何操作都不得改变资产及其授权。 */
@Service
public class AssetFolderService {
    /** 读取并写入当前账号的归类关系。 */
    private final AssetRepository assets;
    /** 每次操作都重新校验空间权限。 */
    private final WorkspaceAccessService access;
    /** 不记录私人名称或内容标题。 */
    private final AuditService audit;

    /** 注入资产端口、授权与审计服务。 */
    public AssetFolderService(AssetRepository assets, WorkspaceAccessService access, AuditService audit) {
        this.assets = assets;
        this.access = access;
        this.audit = audit;
    }

    /** 只返回当前成员自己的目录。 */
    @Transactional(readOnly = true)
    public List<AssetFolder> list(UUID ws, UUID actor, RequestMetadata request) {
        access.require(ws, actor, WorkspacePermission.ASSET_READ, request);
        return assets.folders(ws, actor);
    }

    /** 锁定本人目录，版本不匹配时不执行覆盖。 */
    private void check(UUID ws, UUID actor, UUID id, Long version) {
        var folder = assets.folder(ws, actor, id, true).orElseThrow(() -> new ApplicationExceptions.NotFound("文件夹不存在"));
        if (version == null) throw new ApplicationExceptions.BadRequest("请提供文件夹版本");
        if (version != folder.lockVersion()) throw new ApplicationExceptions.Conflict("文件夹已变化，请刷新后重试");
    }

    /** 新建时生成稳定标识，改名仅递增文件夹版本。 */
    @Transactional
    public AssetFolder save(UUID ws, UUID actor, UUID id, String name, Long version, RequestMetadata request) {
        access.require(ws, actor, WorkspacePermission.ASSET_READ, request);
        boolean create = id == null;
        if (!create) check(ws, actor, id, version);
        else if (version != null) throw new ApplicationExceptions.BadRequest("新建时不需要文件夹版本");
        AssetFolder folder;
        try {
            folder = new AssetFolder(
                    create ? UUID.randomUUID() : id, AssetFolder.normalize(name), create ? 0 : version + 1);
        } catch (IllegalArgumentException e) {
            throw new ApplicationExceptions.BadRequest(e.getMessage());
        }
        assets.saveFolder(ws, actor, folder, create);
        audit.recordSuccess(
                AuditContext.actor(ws, actor, request),
                create ? AuditAction.FOLDER_CREATE : AuditAction.FOLDER_RENAME,
                "AssetFolder",
                folder.id());
        return folder;
    }

    /** 删除个人目录只解除归类，不删除文件与资产。 */
    @Transactional
    public void delete(UUID ws, UUID actor, UUID id, long version, RequestMetadata request) {
        access.require(ws, actor, WorkspacePermission.ASSET_READ, request);
        check(ws, actor, id, version);
        assets.deleteFolder(ws, actor, id, version);
        audit.recordSuccess(AuditContext.actor(ws, actor, request), AuditAction.FOLDER_DELETE, "AssetFolder", id);
    }

    /** 校验整个批次可见后再修改，按稳定顺序写入，避免交叉移动时锁顺序相反。 */
    @Transactional
    public void organize(
            UUID ws, UUID actor, UUID folderId, boolean unfiled, List<UUID> assetIds, RequestMetadata request) {
        var context = access.require(ws, actor, WorkspacePermission.ASSET_READ, request);
        if ((folderId == null) != unfiled) throw new ApplicationExceptions.BadRequest("请选择文件夹或明确移至未归类");
        if (folderId != null && assets.folder(ws, actor, folderId, true).isEmpty())
            throw new ApplicationExceptions.NotFound("文件夹不存在");
        var ids = assetIds.stream().distinct().sorted().toList();
        if (ids.size() != assetIds.size()) throw new ApplicationExceptions.BadRequest("请勿重复选择同一份内容");
        if (assets.countVisible(ws, ContentScope.restrictedActor(context), ids) != ids.size())
            throw new ApplicationExceptions.NotFound("部分内容已不可见，请刷新后重新选择");
        assets.fileAssets(ws, actor, folderId, ids);
        audit.recordSuccess(
                AuditContext.actor(ws, actor, request), AuditAction.FOLDER_ORGANIZE, "AssetFolder", folderId);
    }
}
