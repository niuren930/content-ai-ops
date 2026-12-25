package com.contentaiops.platform.workspace;

import java.util.List;
import java.util.UUID;
import com.contentaiops.platform.audit.AuditEvent;
import com.contentaiops.platform.common.api.ApiResponse;
import com.contentaiops.platform.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/workspaces")
/** 提供工作空间列表、创建、成员管理和审计查询接口。 */
public class WorkspaceController {
    private final WorkspaceApplicationService workspaces;
    private final CurrentUser currentUser;

    /** 创建工作空间控制器并注入访问、用户和审计服务。 */
    public WorkspaceController(WorkspaceApplicationService workspaces, CurrentUser currentUser) {
        this.workspaces = workspaces;
        this.currentUser = currentUser;
    }

    /** 返回当前用户有权访问的活跃工作空间。 */
    @GetMapping
    public ApiResponse<List<Workspace>> list() {
        return ApiResponse.success(workspaces.list(currentUser.requireId()));
    }

    /** 创建工作空间，并让当前用户成为 OWNER。 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Workspace> create(@Valid @RequestBody CreateWorkspaceRequest request) {
        return ApiResponse.success(workspaces.create(request.name(), request.timezone(), currentUser.requireId()));
    }

    /** 返回工作空间成员；仅 OWNER 和 ADMIN 可查看。 */
    @GetMapping("/{workspaceId}/members")
    public ApiResponse<List<WorkspaceMembership>> members(@PathVariable UUID workspaceId) {
        return ApiResponse.success(workspaces.members(workspaceId, currentUser.requireId()));
    }

    /** 将已有账户加入工作空间；仅 OWNER 和 ADMIN 可操作。 */
    @PostMapping("/{workspaceId}/members")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<WorkspaceMembership> addMember(@PathVariable UUID workspaceId,
            @Valid @RequestBody AddMemberRequest request) {
        return ApiResponse.success(workspaces.addMember(workspaceId, request.username(), request.role(),
                currentUser.requireId()));
    }

    /** 返回工作空间最近的审计事件；仅 OWNER 和 ADMIN 可查看。 */
    @GetMapping("/{workspaceId}/audit")
    public ApiResponse<List<AuditEvent>> audit(@PathVariable UUID workspaceId,
            @RequestParam(defaultValue = "50") int limit) {
        return ApiResponse.success(workspaces.audit(workspaceId, limit, currentUser.requireId()));
    }

    /** 创建工作空间请求参数。 */
    public record CreateWorkspaceRequest(@NotBlank @Size(max = 160) String name,
            @NotBlank @Size(max = 64) String timezone) {
    }

    /** 添加成员请求参数。 */
    public record AddMemberRequest(@NotBlank String username,
            @NotBlank @Size(max = 32) String role) {
    }
}

