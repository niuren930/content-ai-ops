package com.contentaiops.platform.workspace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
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
import com.contentaiops.platform.domain.workspace.WorkspaceMode;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.Set;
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
        when(workspaces.create(
                        "Team",
                        "UTC",
                        actorId,
                        WorkspaceMode.ENTERPRISE,
                        false,
                        WorkspaceMode.ENTERPRISE.defaults(),
                        null))
                .thenReturn(workspace);

        Workspace result = service.create(" Team ", " UTC ", actorId, REQUEST);

        assertEquals(workspace, result);
        verify(workspaces)
                .create(
                        "Team",
                        "UTC",
                        actorId,
                        WorkspaceMode.ENTERPRISE,
                        false,
                        WorkspaceMode.ENTERPRISE.defaults(),
                        null);
        verify(audit)
                .recordSuccess(
                        AuditContext.actor(workspace.id(), actorId, REQUEST),
                        AuditAction.WORKSPACE_CREATE,
                        "Workspace",
                        workspace.id());
    }

    @Test
    void invalidWorkspaceTimezoneIsRejectedBeforeCreatingAnyData() {
        assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> service.create("Team", "Invalid/Timezone", UUID.randomUUID(), REQUEST));
        verify(workspaces, never()).create(any(), any(), any());
        verify(workspaces, never()).create(any(), any(), any(), any(), org.mockito.ArgumentMatchers.anyBoolean());
        verify(workspaces, never())
                .create(any(), any(), any(), any(), org.mockito.ArgumentMatchers.anyBoolean(), any(), any());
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
        when(workspaces.addMember(
                        workspaceId, userId, "alice", "Alice", Set.of(WorkspaceRole.ADMIN), MembershipStatus.ACTIVE))
                .thenReturn(membership);

        WorkspaceMembership result = service.addMember(workspaceId, "alice", "admin", actorId, REQUEST);

        assertEquals(WorkspaceRole.ADMIN, result.roleCode());
        verify(workspaces)
                .addMember(workspaceId, userId, "alice", "Alice", Set.of(WorkspaceRole.ADMIN), MembershipStatus.ACTIVE);
    }

    @Test
    void rejectsDisablingLastAdministratorWithoutWriting() {
        UUID workspaceId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        WorkspaceMembership member = new WorkspaceMembership(
                workspaceId, actorId, "owner", "Owner", Set.of(WorkspaceRole.OWNER), MembershipStatus.ACTIVE, 2L);
        when(access.require(workspaceId, actorId, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, REQUEST))
                .thenReturn(new WorkspaceContext(workspaceId, actorId, member));
        when(workspaces.findMembership(workspaceId, actorId)).thenReturn(Optional.of(member));
        when(workspaces.countOtherActiveAdministrators(workspaceId, actorId)).thenReturn(0L);
        assertThrows(
                ApplicationExceptions.Conflict.class,
                () -> service.updateMember(workspaceId, actorId, Set.of("OWNER"), "DISABLED", 2L, actorId, REQUEST));
        verify(workspaces).lockMembershipChanges(workspaceId);
        verify(workspaces, never()).updateMember(any(), any(), any(), any(), anyLong());
    }

    @Test
    void rejectsStaleMemberConfigurationAndDoesNotOverwriteRoles() {
        UUID workspaceId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        WorkspaceMembership member = new WorkspaceMembership(
                workspaceId, actorId, "owner", "Owner", Set.of(WorkspaceRole.OWNER), MembershipStatus.ACTIVE, 3L);
        when(access.require(workspaceId, actorId, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, REQUEST))
                .thenReturn(new WorkspaceContext(workspaceId, actorId, member));
        when(workspaces.findMembership(workspaceId, actorId)).thenReturn(Optional.of(member));
        assertThrows(
                ApplicationExceptions.Conflict.class,
                () -> service.updateMember(
                        workspaceId, actorId, Set.of("OWNER", "OPERATOR"), "ACTIVE", 2L, actorId, REQUEST));
        verify(workspaces, never()).updateMember(any(), any(), any(), any(), anyLong());
    }

    @Test
    void explicitlyAssignsBusinessRoleWithoutRemovingOwnerAndAuditsChange() {
        UUID workspaceId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        WorkspaceMembership member = new WorkspaceMembership(
                workspaceId, actorId, "owner", "Owner", WorkspaceRole.OWNER, MembershipStatus.ACTIVE);
        WorkspaceMembership saved = new WorkspaceMembership(
                workspaceId,
                actorId,
                "owner",
                "Owner",
                Set.of(WorkspaceRole.OWNER, WorkspaceRole.OPERATOR),
                MembershipStatus.ACTIVE,
                1L);
        when(access.require(workspaceId, actorId, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, REQUEST))
                .thenReturn(new WorkspaceContext(workspaceId, actorId, member));
        when(workspaces.findMembership(workspaceId, actorId)).thenReturn(Optional.of(member));
        when(workspaces.updateMember(workspaceId, actorId, saved.roles(), MembershipStatus.ACTIVE, 0L))
                .thenReturn(saved);
        assertEquals(
                saved,
                service.updateMember(
                        workspaceId, actorId, Set.of("OWNER", "OPERATOR"), "ACTIVE", 0L, actorId, REQUEST));
        verify(audit)
                .recordSuccess(
                        AuditContext.actor(workspaceId, actorId, REQUEST),
                        AuditAction.MEMBERSHIP_UPDATE,
                        "Membership",
                        actorId);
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
