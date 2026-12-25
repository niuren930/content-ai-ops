package com.contentaiops.platform.workspace;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import cn.dev33.satoken.stp.StpUtil;
import com.contentaiops.platform.audit.AuditEvent;
import com.contentaiops.platform.audit.AuditEventRepository;
import com.contentaiops.platform.audit.AuditService;
import com.contentaiops.platform.common.ApiExceptions;
import com.contentaiops.platform.identity.UserAccount;
import com.contentaiops.platform.identity.UserRepository;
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
    private final WorkspaceRepository workspaces;
    private final WorkspaceAccessService access;
    private final UserRepository users;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final AuditEventRepository auditEvents;

    /** 创建工作空间控制器并注入访问、用户和审计服务。 */
    public WorkspaceController(WorkspaceRepository workspaces, WorkspaceAccessService access, UserRepository users,
            CurrentUser currentUser, AuditService audit, AuditEventRepository auditEvents) {
        this.workspaces = workspaces;
        this.access = access;
        this.users = users;
        this.currentUser = currentUser;
        this.audit = audit;
        this.auditEvents = auditEvents;
    }

    /** 返回当前用户有权访问的活跃工作空间。 */
    @GetMapping
    public List<Workspace> list() {
        UUID userId = currentUser.requireId();
        audit.record(null, userId, userId.toString(), "WORKSPACE_LIST", "Workspace", null, "SUCCESS");
        return workspaces.findForUser(userId);
    }

    /** 创建工作空间，并让当前用户成为 OWNER。 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Workspace create(@Valid @RequestBody CreateWorkspaceRequest request) {
        UUID userId = currentUser.requireId();
        Workspace workspace = workspaces.create(request.name().trim(), request.timezone().trim(), userId);
        audit.record(workspace.id(), userId, userId.toString(), "WORKSPACE_CREATE", "Workspace", workspace.id(), "SUCCESS");
        return workspace;
    }

    /** 返回工作空间成员；仅 OWNER 和 ADMIN 可查看。 */
    @GetMapping("/{workspaceId}/members")
    public List<WorkspaceMembership> members(@PathVariable UUID workspaceId) {
        UUID userId = currentUser.requireId();
        access.require(workspaceId, userId, Set.of("OWNER", "ADMIN"));
        audit.record(workspaceId, userId, userId.toString(), "MEMBERSHIP_LIST", "Workspace", workspaceId, "SUCCESS");
        return workspaces.findMembers(workspaceId);
    }

    /** 将已有账户加入工作空间；仅 OWNER 和 ADMIN 可操作。 */
    @PostMapping("/{workspaceId}/members")
    @ResponseStatus(HttpStatus.CREATED)
    public WorkspaceMembership addMember(@PathVariable UUID workspaceId, @Valid @RequestBody AddMemberRequest request) {
        UUID actorId = currentUser.requireId();
        access.require(workspaceId, actorId, Set.of("OWNER", "ADMIN"));
        UserAccount user = users.findByUsername(request.username().trim().toLowerCase())
                .orElseThrow(() -> new ApiExceptions.NotFound("User not found"));
        if (workspaces.findMembership(workspaceId, user.id()).isPresent()) {
            throw new ApiExceptions.Conflict("User is already a workspace member");
        }
        WorkspaceMembership membership = workspaces.addMember(workspaceId, user.id(), user.username(), user.displayName(), request.role());
        audit.record(workspaceId, actorId, user.username(), "MEMBERSHIP_ADD", "Membership", user.id(), "SUCCESS");
        return membership;
    }

    /** 返回工作空间最近的审计事件；仅 OWNER 和 ADMIN 可查看。 */
    @GetMapping("/{workspaceId}/audit")
    public List<AuditEvent> audit(@PathVariable UUID workspaceId, @RequestParam(defaultValue = "50") int limit) {
        UUID userId = currentUser.requireId();
        access.require(workspaceId, userId, Set.of("OWNER", "ADMIN"));
        return auditEvents.findByWorkspace(workspaceId, limit);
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

