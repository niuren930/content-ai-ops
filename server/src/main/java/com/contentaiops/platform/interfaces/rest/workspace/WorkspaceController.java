package com.contentaiops.platform.interfaces.rest.workspace;

import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.application.workspace.WorkspaceApplicationService;
import com.contentaiops.platform.common.api.ApiResponse;
import com.contentaiops.platform.interfaces.rest.workspace.dto.AddMemberRequest;
import com.contentaiops.platform.interfaces.rest.workspace.dto.AuditEventResponse;
import com.contentaiops.platform.interfaces.rest.workspace.dto.CreateWorkspaceRequest;
import com.contentaiops.platform.interfaces.rest.workspace.dto.WorkspaceMemberResponse;
import com.contentaiops.platform.interfaces.rest.workspace.dto.WorkspaceResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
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
@Validated
/** 工作空间 HTTP 适配器，只负责协议转换。 */
public class WorkspaceController {
    private final WorkspaceApplicationService workspaces;
    private final CurrentUser currentUser;

    public WorkspaceController(WorkspaceApplicationService workspaces, CurrentUser currentUser) {
        this.workspaces = workspaces;
        this.currentUser = currentUser;
    }

    @GetMapping
    public ApiResponse<List<WorkspaceResponse>> list() {
        return ApiResponse.success(workspaces.list(currentUser.requireId()).stream()
                .map(WorkspaceResponse::from)
                .toList());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<WorkspaceResponse> create(@Valid @RequestBody CreateWorkspaceRequest request) {
        return ApiResponse.success(
                WorkspaceResponse.from(workspaces.create(request.name(), request.timezone(), currentUser.requireId())));
    }

    @GetMapping("/{workspaceId}/members")
    public ApiResponse<List<WorkspaceMemberResponse>> members(@PathVariable UUID workspaceId) {
        return ApiResponse.success(workspaces.members(workspaceId, currentUser.requireId()).stream()
                .map(WorkspaceMemberResponse::from)
                .toList());
    }

    @PostMapping("/{workspaceId}/members")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<WorkspaceMemberResponse> addMember(
            @PathVariable UUID workspaceId, @Valid @RequestBody AddMemberRequest request) {
        return ApiResponse.success(WorkspaceMemberResponse.from(
                workspaces.addMember(workspaceId, request.username(), request.role(), currentUser.requireId())));
    }

    @GetMapping("/{workspaceId}/audit")
    public ApiResponse<List<AuditEventResponse>> audit(
            @PathVariable UUID workspaceId, @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit) {
        return ApiResponse.success(workspaces.audit(workspaceId, limit, currentUser.requireId()).stream()
                .map(AuditEventResponse::from)
                .toList());
    }
}
