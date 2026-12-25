package com.contentaiops.platform.application.workspace;

import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.port.out.audit.AuditEventRepository;
import com.contentaiops.platform.application.port.out.identity.UserAccountRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.common.ApiExceptions;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.audit.AuditEvent;
import com.contentaiops.platform.domain.identity.UserAccount;
import com.contentaiops.platform.domain.workspace.MembershipStatus;
import com.contentaiops.platform.domain.workspace.Workspace;
import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 编排工作空间用例，集中管理事务、权限和审计边界。 */
@Service
public class WorkspaceApplicationService {
    private final WorkspaceRepository workspaces;
    private final WorkspaceAccessService access;
    private final UserAccountRepository users;
    private final AuditService audit;
    private final AuditEventRepository auditEvents;

    public WorkspaceApplicationService(
            WorkspaceRepository workspaces,
            WorkspaceAccessService access,
            UserAccountRepository users,
            AuditService audit,
            AuditEventRepository auditEvents) {
        this.workspaces = workspaces;
        this.access = access;
        this.users = users;
        this.audit = audit;
        this.auditEvents = auditEvents;
    }

    /** 列出当前用户参与的全部工作空间。 */
    @Transactional(readOnly = true)
    public List<Workspace> list(UUID userId) {
        audit.recordSuccess(null, userId, userId.toString(), AuditAction.WORKSPACE_LIST, "Workspace", null);
        return workspaces.findForUser(userId);
    }

    /** 创建工作空间，并把创建者登记为 OWNER。 */
    @Transactional
    public Workspace create(String name, String timezone, UUID actorId) {
        Workspace workspace = workspaces.create(name.trim(), timezone.trim(), actorId);
        audit.recordSuccess(
                workspace.id(), actorId, actorId.toString(), AuditAction.WORKSPACE_CREATE, "Workspace", workspace.id());
        return workspace;
    }

    /** 列出工作空间成员，仅限拥有成员管理权限的角色。 */
    @Transactional(readOnly = true)
    public List<WorkspaceMembership> members(UUID workspaceId, UUID actorId) {
        access.require(workspaceId, actorId, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS);
        audit.recordSuccess(
                workspaceId, actorId, actorId.toString(), AuditAction.MEMBERSHIP_LIST, "Workspace", workspaceId);
        return workspaces.findMembers(workspaceId);
    }

    /** 添加成员；OWNER 只能通过创建工作空间获得，不允许显式分配。 */
    @Transactional
    public WorkspaceMembership addMember(UUID workspaceId, String username, String role, UUID actorId) {
        access.require(workspaceId, actorId, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS);
        WorkspaceRole workspaceRole = WorkspaceRole.parse(role)
                .filter(candidate -> candidate != WorkspaceRole.OWNER)
                .orElseThrow(() -> new ApiExceptions.BadRequest("Invalid workspace role"));

        UserAccount user = users.findByUsername(username.trim().toLowerCase(Locale.ROOT))
                .orElseThrow(() -> new ApiExceptions.NotFound("User not found"));
        if (workspaces.findMembership(workspaceId, user.id()).isPresent()) {
            throw new ApiExceptions.Conflict("User is already a workspace member");
        }
        try {
            WorkspaceMembership membership = workspaces.addMember(
                    workspaceId,
                    user.id(),
                    user.username(),
                    user.displayName(),
                    workspaceRole,
                    MembershipStatus.ACTIVE);
            audit.recordSuccess(
                    workspaceId, actorId, user.username(), AuditAction.MEMBERSHIP_ADD, "Membership", user.id());
            return membership;
        } catch (DataIntegrityViolationException exception) {
            throw new ApiExceptions.Conflict("User is already a workspace member");
        }
    }

    /** 分页查询工作空间审计事件。 */
    @Transactional(readOnly = true)
    public List<AuditEvent> audit(UUID workspaceId, int limit, UUID actorId) {
        access.require(workspaceId, actorId, WorkspacePermission.WORKSPACE_VIEW_AUDIT);
        return auditEvents.findByWorkspace(workspaceId, limit);
    }
}
