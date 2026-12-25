package com.contentaiops.platform.application.workspace;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.port.out.audit.AuditEventRepository;
import com.contentaiops.platform.application.port.out.identity.UserAccountRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.common.ApiExceptions;
import com.contentaiops.platform.domain.audit.AuditEvent;
import com.contentaiops.platform.domain.identity.UserAccount;
import com.contentaiops.platform.domain.workspace.Workspace;
import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;

/** 编排工作空间用例，集中管理事务、权限和审计边界。 */
@Service
public class WorkspaceApplicationService {
    private static final Set<WorkspaceRole> ADMIN_ROLES = Set.of(WorkspaceRole.OWNER, WorkspaceRole.ADMIN);

    private final WorkspaceRepository workspaces;
    private final WorkspaceAccessService access;
    private final UserAccountRepository users;
    private final AuditService audit;
    private final AuditEventRepository auditEvents;

    public WorkspaceApplicationService(WorkspaceRepository workspaces, WorkspaceAccessService access,
            UserAccountRepository users, AuditService audit, AuditEventRepository auditEvents) {
        this.workspaces = workspaces;
        this.access = access;
        this.users = users;
        this.audit = audit;
        this.auditEvents = auditEvents;
    }

    public List<Workspace> list(UUID userId) {
        audit.record(null, userId, userId.toString(), "WORKSPACE_LIST", "Workspace", null, "SUCCESS");
        return workspaces.findForUser(userId);
    }

    @Transactional
    public Workspace create(String name, String timezone, UUID actorId) {
        Workspace workspace = workspaces.create(name.trim(), timezone.trim(), actorId);
        audit.record(workspace.id(), actorId, actorId.toString(), "WORKSPACE_CREATE", "Workspace", workspace.id(), "SUCCESS");
        return workspace;
    }

    public List<WorkspaceMembership> members(UUID workspaceId, UUID actorId) {
        access.require(workspaceId, actorId, ADMIN_ROLES);
        audit.record(workspaceId, actorId, actorId.toString(), "MEMBERSHIP_LIST", "Workspace", workspaceId, "SUCCESS");
        return workspaces.findMembers(workspaceId);
    }

    @Transactional
    public WorkspaceMembership addMember(UUID workspaceId, String username, String role, UUID actorId) {
        access.require(workspaceId, actorId, ADMIN_ROLES);
        WorkspaceRole workspaceRole = WorkspaceRole.parse(role)
                .orElseThrow(() -> new ApiExceptions.BadRequest("Invalid workspace role"));
        if (workspaceRole == WorkspaceRole.OWNER) {
            throw new ApiExceptions.BadRequest("OWNER role cannot be assigned to a new member");
        }

        UserAccount user = users.findByUsername(username.trim().toLowerCase(Locale.ROOT))
                .orElseThrow(() -> new ApiExceptions.NotFound("User not found"));
        if (workspaces.findMembership(workspaceId, user.id()).isPresent()) {
            throw new ApiExceptions.Conflict("User is already a workspace member");
        }
        try {
            WorkspaceMembership membership = workspaces.addMember(workspaceId, user.id(), user.username(),
                    user.displayName(), workspaceRole);
            audit.record(workspaceId, actorId, user.username(), "MEMBERSHIP_ADD", "Membership", user.id(), "SUCCESS");
            return membership;
        } catch (DataIntegrityViolationException exception) {
            throw new ApiExceptions.Conflict("User is already a workspace member");
        }
    }

    public List<AuditEvent> audit(UUID workspaceId, int limit, UUID actorId) {
        access.require(workspaceId, actorId, ADMIN_ROLES);
        return auditEvents.findByWorkspace(workspaceId, limit);
    }
}
