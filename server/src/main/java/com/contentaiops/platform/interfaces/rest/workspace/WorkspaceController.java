package com.contentaiops.platform.interfaces.rest.workspace;

import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.application.setup.WorkspaceSetupService;
import com.contentaiops.platform.application.workspace.WorkspaceApplicationService;
import com.contentaiops.platform.domain.workspace.WorkspaceTemplate;
import com.contentaiops.platform.interfaces.rest.common.ApiResponse;
import com.contentaiops.platform.interfaces.rest.common.PageResponse;
import com.contentaiops.platform.interfaces.rest.common.RequestMetadataFactory;
import com.contentaiops.platform.interfaces.rest.workspace.dto.AddMemberRequest;
import com.contentaiops.platform.interfaces.rest.workspace.dto.AuditEventResponse;
import com.contentaiops.platform.interfaces.rest.workspace.dto.ChangeAudiencesRequest;
import com.contentaiops.platform.interfaces.rest.workspace.dto.CreateWorkspaceRequest;
import com.contentaiops.platform.interfaces.rest.workspace.dto.UpdateAudiencesRequest;
import com.contentaiops.platform.interfaces.rest.workspace.dto.UpdateFeaturesRequest;
import com.contentaiops.platform.interfaces.rest.workspace.dto.UpdateMemberRequest;
import com.contentaiops.platform.interfaces.rest.workspace.dto.WorkspaceMemberResponse;
import com.contentaiops.platform.interfaces.rest.workspace.dto.WorkspaceResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 工作空间 HTTP 适配器，只负责协议转换。 */
@RestController
@RequestMapping("/api/v1/workspaces")
@Validated
public class WorkspaceController {
    private final WorkspaceApplicationService workspaces;
    private final CurrentUser currentUser;
    /** 模板预览与空间初始化入口。 */
    private final WorkspaceSetupService setup;

    /** 创建工作空间接口适配器并注入工作空间用例与当前用户端口。 */
    public WorkspaceController(
            WorkspaceApplicationService workspaces, CurrentUser currentUser, WorkspaceSetupService setup) {
        this.setup = setup;
        this.workspaces = workspaces;
        this.currentUser = currentUser;
    }

    /** 分页查询当前用户可访问的工作空间。 */
    @GetMapping
    public ApiResponse<PageResponse<WorkspaceResponse>> list(
            @RequestParam(defaultValue = "0") @Min(value = 0, message = ErrorMessages.PAGE_CANNOT_BE_NEGATIVE) int page,
            @RequestParam(defaultValue = "20")
                    @Min(value = 1, message = ErrorMessages.SIZE_TOO_SMALL)
                    @Max(value = 100, message = ErrorMessages.SIZE_TOO_LARGE)
                    int size) {
        var result =
                workspaces.list(currentUser.requireId(), new PageRequest(page, size), RequestMetadataFactory.current());
        return ApiResponse.success(PageResponse.from(result, WorkspaceResponse::from));
    }

    /** 目录只有公开的配置说明，需登录后读取。 */
    @GetMapping("/templates")
    public ApiResponse<List<WorkspaceTemplate>> templates() {
        currentUser.requireId();
        return ApiResponse.success(setup.templates());
    }

    /** 创建新的工作空间，并将当前用户登记为所有者。 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<WorkspaceResponse> create(@Valid @RequestBody CreateWorkspaceRequest request) {
        return ApiResponse.success(WorkspaceResponse.from(setup.create(
                request.name(),
                request.timezone(),
                currentUser.requireId(),
                RequestMetadataFactory.current(),
                request.mode(),
                request.joinAsProducer(),
                request.templateCode(),
                request.enabledFeatures(),
                request.templateRoles(),
                request.includeSamples())));
    }

    /** 替换当前空间的预设和可选模块，保留数据和角色。 */
    @PutMapping("/{workspaceId}/features")
    public ApiResponse<WorkspaceResponse> updateFeatures(
            @PathVariable UUID workspaceId, @Valid @RequestBody UpdateFeaturesRequest request) {
        return ApiResponse.success(WorkspaceResponse.from(workspaces.updateFeatures(
                workspaceId,
                request.mode(),
                request.enabledFeatures(),
                request.lockVersion(),
                currentUser.requireId(),
                RequestMetadataFactory.current())));
    }

    /** 分页查询工作空间成员列表。 */
    @GetMapping("/{workspaceId}/members")
    public ApiResponse<PageResponse<WorkspaceMemberResponse>> members(
            @PathVariable UUID workspaceId,
            @RequestParam(defaultValue = "0") @Min(value = 0, message = ErrorMessages.PAGE_CANNOT_BE_NEGATIVE) int page,
            @RequestParam(defaultValue = "20")
                    @Min(value = 1, message = ErrorMessages.SIZE_TOO_SMALL)
                    @Max(value = 100, message = ErrorMessages.SIZE_TOO_LARGE)
                    int size) {
        var result = workspaces.members(
                workspaceId, new PageRequest(page, size), currentUser.requireId(), RequestMetadataFactory.current());
        return ApiResponse.success(PageResponse.from(result, WorkspaceMemberResponse::from));
    }

    /** 向工作空间添加已有用户作为新成员。 */
    @PostMapping("/{workspaceId}/members")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<WorkspaceMemberResponse> addMember(
            @PathVariable UUID workspaceId, @Valid @RequestBody AddMemberRequest request) {
        return ApiResponse.success(WorkspaceMemberResponse.from(workspaces.addMember(
                workspaceId,
                request.username(),
                request.assignedRoles(),
                currentUser.requireId(),
                RequestMetadataFactory.current())));
    }

    /** 每个有效成员均可查询自己的角色与操作权。 */
    @GetMapping("/{workspaceId}/members/me")
    public ApiResponse<WorkspaceMemberResponse> currentMembership(@PathVariable UUID workspaceId) {
        return ApiResponse.success(WorkspaceMemberResponse.from(
                workspaces.currentMembership(workspaceId, currentUser.requireId(), RequestMetadataFactory.current())));
    }

    /** 更新指定成员的角色和状态，需携带读取到的并发版本号。 */
    @PutMapping("/{workspaceId}/members/{userId}")
    public ApiResponse<WorkspaceMemberResponse> updateMember(
            @PathVariable UUID workspaceId,
            @PathVariable UUID userId,
            @Valid @RequestBody UpdateMemberRequest request) {
        return ApiResponse.success(WorkspaceMemberResponse.from(workspaces.updateMember(
                workspaceId,
                userId,
                request.roles(),
                request.deniedPermissions(),
                request.status(),
                request.lockVersion(),
                currentUser.requireId(),
                RequestMetadataFactory.current())));
    }

    /** 返回用于填写计划的受众组名建议。 */
    @GetMapping("/{workspaceId}/audience-groups")
    public ApiResponse<List<String>> audienceNames(
            @PathVariable UUID workspaceId, @RequestParam(defaultValue = "") @Size(max = 160) String query) {
        return ApiResponse.success(workspaces.audienceNames(
                workspaceId, query, currentUser.requireId(), RequestMetadataFactory.current()));
    }

    /** 批量调整指定受众组的成员，任何一项失败均不保存。 */
    @PutMapping("/{workspaceId}/audience-groups/members")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changeAudiences(@PathVariable UUID workspaceId, @Valid @RequestBody ChangeAudiencesRequest request) {
        var targets = request.members().stream()
                .map(item -> new WorkspaceApplicationService.AudienceTarget(item.userId(), item.lockVersion()))
                .toList();
        workspaces.changeAudiences(
                workspaceId,
                request.audience(),
                request.action(),
                targets,
                currentUser.requireId(),
                RequestMetadataFactory.current());
    }

    /** 使用并发版本号替换指定成员可领取的受众组配置。 */
    @PutMapping("/{workspaceId}/members/{userId}/audiences")
    public ApiResponse<WorkspaceMemberResponse> updateAudiences(
            @PathVariable UUID workspaceId,
            @PathVariable UUID userId,
            @Valid @RequestBody UpdateAudiencesRequest request) {
        return ApiResponse.success(WorkspaceMemberResponse.from(workspaces.updateAudiences(
                workspaceId,
                userId,
                request.audienceGroups(),
                request.lockVersion(),
                currentUser.requireId(),
                RequestMetadataFactory.current())));
    }

    /** 分页查询工作空间审计事件。 */
    @GetMapping("/{workspaceId}/audit")
    public ApiResponse<PageResponse<AuditEventResponse>> audit(
            @PathVariable UUID workspaceId,
            @RequestParam(defaultValue = "0") @Min(value = 0, message = ErrorMessages.PAGE_CANNOT_BE_NEGATIVE) int page,
            @RequestParam(defaultValue = "20")
                    @Min(value = 1, message = ErrorMessages.SIZE_TOO_SMALL)
                    @Max(value = 100, message = ErrorMessages.SIZE_TOO_LARGE)
                    int size) {
        var result = workspaces.audit(
                workspaceId, new PageRequest(page, size), currentUser.requireId(), RequestMetadataFactory.current());
        return ApiResponse.success(PageResponse.from(result, AuditEventResponse::from));
    }
}
