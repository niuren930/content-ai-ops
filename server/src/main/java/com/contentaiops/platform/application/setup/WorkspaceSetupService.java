package com.contentaiops.platform.application.setup;

import com.contentaiops.platform.application.asset.AssetApplicationService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceTemplateCatalog;
import com.contentaiops.platform.application.workspace.CustomRoleService;
import com.contentaiops.platform.application.workspace.WorkspaceApplicationService;
import com.contentaiops.platform.domain.asset.TeamFolder;
import com.contentaiops.platform.domain.workspace.Workspace;
import com.contentaiops.platform.domain.workspace.WorkspaceFeature;
import com.contentaiops.platform.domain.workspace.WorkspaceMode;
import com.contentaiops.platform.domain.workspace.WorkspaceTemplate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 在工作空间与资产用例之外编排初始化，所有数据与审计同事务提交。 */
@Service
public class WorkspaceSetupService {
    /** 服务端可信模板目录。 */
    private final WorkspaceTemplateCatalog catalog;
    /** 空间及创建人初始化。 */
    private final WorkspaceApplicationService workspaces;
    /** 经管理权限校验的业务角色配置。 */
    private final CustomRoleService roles;
    /** 仅创建未发布的示例内容。 */
    private final AssetApplicationService assets;

    /** 仅用于可信模板初始化空目录，不给创建者增加内容授权。 */
    private final AssetRepository library;

    /** 复用原有业务写入入口。 */
    public WorkspaceSetupService(
            WorkspaceTemplateCatalog catalog,
            WorkspaceApplicationService workspaces,
            CustomRoleService roles,
            AssetApplicationService assets,
            AssetRepository library) {
        this.library = library;
        this.catalog = catalog;
        this.workspaces = workspaces;
        this.roles = roles;
        this.assets = assets;
    }

    /** 登录后浏览内置模板。 */
    public List<WorkspaceTemplate> templates() {
        return catalog.list();
    }

    /** 客户端只能选择模板中的角色子集，不接受自定义权限或样例正文。 */
    @Transactional
    public Workspace create(
            String name,
            String timezone,
            UUID actor,
            RequestMetadata request,
            WorkspaceMode mode,
            boolean producer,
            String code,
            Set<WorkspaceFeature> features,
            Set<String> selected,
            boolean samples) {
        if (code == null) {
            if (selected != null || samples) throw new ApplicationExceptions.BadRequest("请先选择行业模板");
            return workspaces.createConfigured(
                    name,
                    timezone,
                    actor,
                    request,
                    mode,
                    producer,
                    features == null ? mode.defaults() : features,
                    null);
        }
        WorkspaceTemplate template = templates().stream()
                .filter(t -> t.code().equals(code))
                .findFirst()
                .orElseThrow(() -> new ApplicationExceptions.BadRequest("该行业模板已不可用，请重新选择"));
        if (samples && !producer) throw new ApplicationExceptions.BadRequest("添加示例草稿须明确选择兼任制作人");
        if (selected != null
                && !template.roles().stream()
                        .map(WorkspaceTemplate.Role::preset)
                        .toList()
                        .containsAll(selected)) throw new ApplicationExceptions.BadRequest("所选角色不属于当前行业模板");
        Workspace workspace = workspaces.createConfigured(
                name,
                timezone,
                actor,
                request,
                mode,
                producer,
                features == null ? template.features() : features,
                code);
        for (var role : template.roles()) {
            if (selected == null || selected.contains(role.preset()))
                roles.save(
                        workspace.id(),
                        null,
                        role.name(),
                        role.description(),
                        role.scope(),
                        role.permissions(),
                        true,
                        null,
                        actor,
                        request);
        }
        // 与新空间同一事务，不修改已存在的空间目录。
        for (var root : template.folders()) {
            UUID parent = UUID.randomUUID();
            library.saveTeamFolder(workspace.id(), new TeamFolder(parent, null, root.name(), null, 0));
            for (String child : root.children())
                library.saveTeamFolder(workspace.id(), new TeamFolder(UUID.randomUUID(), parent, child, null, 0));
        }
        if (samples) for (String title : template.samples()) assets.create(workspace.id(), title, actor, request);
        return workspace;
    }
}
