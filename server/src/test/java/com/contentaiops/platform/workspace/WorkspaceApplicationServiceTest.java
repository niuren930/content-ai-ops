package com.contentaiops.platform.workspace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.port.out.audit.AuditEventRepository;
import com.contentaiops.platform.application.port.out.identity.UserAccountRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.application.workspace.WorkspaceApplicationService;
import com.contentaiops.platform.application.workspace.WorkspaceContext;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.identity.UserAccount;
import com.contentaiops.platform.domain.identity.UserStatus;
import com.contentaiops.platform.domain.workspace.MembershipStatus;
import com.contentaiops.platform.domain.workspace.Workspace;
import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class WorkspaceApplicationServiceTest {
    private static final RequestMetadata REQUEST = new RequestMetadata("request-1", "trace-1");

    @Mock
    private WorkspaceRepository workspaces;

    @Mock
    private WorkspaceAccessService access;

    @Mock
    private UserAccountRepository users;

    @Mock
    private AuditService audit;

    @Mock
    private AuditEventRepository auditEvents;

    @InjectMocks
    private WorkspaceApplicationService service;

    @Test
    void createsWorkspaceAndAuditsInsideApplicationUseCase() {
        UUID actorId = UUID.randomUUID();
        Workspace workspace = new Workspace(UUID.randomUUID(), "Team", "UTC", OffsetDateTime.now());
        when(workspaces.create("Team", "UTC", actorId)).thenReturn(workspace);

        Workspace result = service.create(" Team ", " UTC ", actorId, REQUEST);

        assertEquals(workspace, result);
        verify(workspaces).create("Team", "UTC", actorId);
        verify(audit)
                .recordSuccess(
                        AuditContext.actor(workspace.id(), actorId, REQUEST),
                        AuditAction.WORKSPACE_CREATE,
                        "Workspace",
                        workspace.id());
    }

    @Test
    void addMemberNormalizesRoleAndRejectsOwner() {
        UUID workspaceId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UserAccount user = new UserAccount(userId, "alice", "hash", "Alice", UserStatus.ACTIVE, OffsetDateTime.now());
        WorkspaceMembership membership = new WorkspaceMembership(
                workspaceId, userId, "alice", "Alice", WorkspaceRole.ADMIN, MembershipStatus.ACTIVE);
        WorkspaceContext context = new WorkspaceContext(
                workspaceId,
                actorId,
                new WorkspaceMembership(
                        workspaceId, actorId, "owner", "Owner", WorkspaceRole.OWNER, MembershipStatus.ACTIVE));
        when(access.require(workspaceId, actorId, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, REQUEST))
                .thenReturn(context);
        when(users.findByUsername("alice")).thenReturn(Optional.of(user));
        when(workspaces.findMembership(workspaceId, userId)).thenReturn(Optional.empty());
        when(workspaces.addMember(workspaceId, userId, "alice", "Alice", WorkspaceRole.ADMIN, MembershipStatus.ACTIVE))
                .thenReturn(membership);

        WorkspaceMembership result = service.addMember(workspaceId, "alice", "admin", actorId, REQUEST);

        assertEquals(WorkspaceRole.ADMIN, result.roleCode());
        verify(workspaces)
                .addMember(workspaceId, userId, "alice", "Alice", WorkspaceRole.ADMIN, MembershipStatus.ACTIVE);
    }

    @Test
    void rejectsUnknownAndOwnerRoles() {
        UUID workspaceId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        WorkspaceContext context = new WorkspaceContext(
                workspaceId,
                actorId,
                new WorkspaceMembership(
                        workspaceId, actorId, "owner", "Owner", WorkspaceRole.OWNER, MembershipStatus.ACTIVE));
        when(access.require(workspaceId, actorId, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, REQUEST))
                .thenReturn(context);

        assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> service.addMember(workspaceId, "alice", "not-a-role", actorId, REQUEST));
        assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> service.addMember(workspaceId, "alice", "OWNER", actorId, REQUEST));
    }
}
