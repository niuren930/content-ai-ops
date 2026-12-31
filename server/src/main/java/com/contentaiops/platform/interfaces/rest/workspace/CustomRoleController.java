package com.contentaiops.platform.interfaces.rest.workspace;

import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.application.workspace.CustomRoleService;
import com.contentaiops.platform.domain.workspace.CustomRole;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import com.contentaiops.platform.interfaces.rest.common.ApiResponse;
import com.contentaiops.platform.interfaces.rest.common.RequestMetadataFactory;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/** 空间角色目录及维护接口，身份与空间只取自会话和路径。 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/roles")
@Validated
public class CustomRoleController {
    /** 空间角色用例。 */
    private final CustomRoleService service;
    /** 当前会话身份。 */
    private final CurrentUser user;

    /** 注入身份及角色用例。 */
    public CustomRoleController(CustomRoleService service, CurrentUser user) {
        this.service = service;
        this.user = user;
    }

    /**
     * 角色编辑请求。
     * @param name 空间内唯一名称
     * @param description 职责说明
     * @param scope 本人关联或全空间
     * @param permissions 操作权限
     * @param enabled 是否启用
     * @param lockVersion 新建不填，编辑必填
     */
    public record Edit(
            @NotBlank @Size(max = 64) String name,
            @Size(max = 240) String description,
            @NotNull CustomRole.Scope scope,
            @NotEmpty Set<@NotNull WorkspacePermission> permissions,
            @NotNull Boolean enabled,
            @PositiveOrZero Long lockVersion) {}

    /**
     * 角色展示模型。
     * @param id 编辑与删除使用的角色标识
     * @param code 分配使用的角色代码
     * @param name 名称
     * @param description 用途
     * @param scope 本角色内数据范围
     * @param permissions 配置的权限
     * @param enabled 启用状态
     * @param lockVersion 版本
     */
    public record View(
            UUID id,
            String code,
            String name,
            String description,
            CustomRole.Scope scope,
            Set<WorkspacePermission> permissions,
            boolean enabled,
            long lockVersion) {
        /** 转换服务端快照。 */
        static View from(CustomRole r) {
            return new View(
                    r.id(),
                    r.code(),
                    r.name(),
                    r.description(),
                    r.scope(),
                    r.permissions(),
                    r.enabled(),
                    r.lockVersion());
        }
    }

    /**
     * 空间权限目录。
     * @param customRoles 自定义角色
     * @param builtIns 内置权限矩阵，仅供查看与复制
     * @param relatedPermissions 支持按归属筛选的操作
     */
    public record Catalog(
            List<View> customRoles,
            Map<String, List<WorkspacePermission>> builtIns,
            Set<WorkspacePermission> relatedPermissions) {}

    /** 列出角色和权限选项。 */
    @GetMapping
    public ApiResponse<Catalog> list(@PathVariable UUID workspaceId) {
        var roles = service.list(workspaceId, user.requireId(), RequestMetadataFactory.current());
        var matrix = Arrays.stream(WorkspaceRole.values())
                .collect(Collectors.toMap(WorkspaceRole::name, role -> Arrays.stream(WorkspacePermission.values())
                        .filter(role::allows)
                        .toList()));
        return ApiResponse.success(new Catalog(roles.stream().map(View::from).toList(), matrix, CustomRole.RELATED));
    }
    /** 新建业务角色。 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<View> create(@PathVariable UUID workspaceId, @Valid @RequestBody Edit body) {
        return save(workspaceId, null, body);
    }
    /** 整体替换角色配置。 */
    @PutMapping("/{roleId}")
    public ApiResponse<View> update(
            @PathVariable UUID workspaceId, @PathVariable UUID roleId, @Valid @RequestBody Edit body) {
        return save(workspaceId, roleId, body);
    }
    /** 转交经校验的配置字段。 */
    private ApiResponse<View> save(UUID ws, UUID id, Edit b) {
        return ApiResponse.success(View.from(service.save(
                ws,
                id,
                b.name(),
                b.description(),
                b.scope(),
                b.permissions(),
                b.enabled(),
                b.lockVersion(),
                user.requireId(),
                RequestMetadataFactory.current())));
    }
    /** 删除未使用的自定义角色。 */
    @DeleteMapping("/{roleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @PathVariable UUID workspaceId, @PathVariable UUID roleId, @RequestParam @PositiveOrZero long lockVersion) {
        service.delete(workspaceId, roleId, lockVersion, user.requireId(), RequestMetadataFactory.current());
    }
}
