package com.contentaiops.platform.workspace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.application.workspace.WorkspaceContext;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.workspace.MembershipStatus;
import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class WorkspaceAccessServiceTest {
    private static final RequestMetadata REQUEST = new RequestMetadata("request-1", "trace-1");

    @Mock
    private WorkspaceRepository repository;

    @Mock
    private AuditService audit;

    @InjectMocks
    private WorkspaceAccessService service;

    @Test
    void allowsActiveMemberWithAllowedPermission() {
        UUID workspaceId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        WorkspaceMembership membership = new WorkspaceMembership(
                workspaceId, userId, "alice", "Alice", WorkspaceRole.ADMIN, MembershipStatus.ACTIVE);
        when(repository.findMembership(workspaceId, userId)).thenReturn(Optional.of(membership));

        WorkspaceContext result =
                service.require(workspaceId, userId, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, REQUEST);

        assertEquals(WorkspaceRole.ADMIN, result.membership().roleCode());
    }

    @Test
    void rejectsUserFromAnotherWorkspaceAndAuditsDeniedAccess() {
        UUID workspaceId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        when(repository.findMembership(workspaceId, userId)).thenReturn(Optional.empty());

        assertThrows(
                ApplicationExceptions.Forbidden.class,
                () -> service.require(workspaceId, userId, WorkspacePermission.ASSET_READ, REQUEST));
        verify(audit)
                .recordDenied(
                        AuditContext.actor(workspaceId, userId, REQUEST),
                        AuditAction.WORKSPACE_ACCESS,
                        "Workspace",
                        workspaceId);
    }

    @Test
    void rejectsInactiveMember() {
        UUID workspaceId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        WorkspaceMembership membership = new WorkspaceMembership(
                workspaceId, userId, "alice", "Alice", WorkspaceRole.ADMIN, MembershipStatus.DISABLED);
        when(repository.findMembership(workspaceId, userId)).thenReturn(Optional.of(membership));

        assertThrows(
                ApplicationExceptions.Forbidden.class,
                () -> service.require(workspaceId, userId, WorkspacePermission.ASSET_READ, REQUEST));
    }

    @Test
    void rejectsActiveMemberWithoutPermission() {
        UUID workspaceId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        WorkspaceMembership membership = new WorkspaceMembership(
                workspaceId, userId, "viewer", "Viewer", WorkspaceRole.VIEWER, MembershipStatus.ACTIVE);
        when(repository.findMembership(workspaceId, userId)).thenReturn(Optional.of(membership));

        assertThrows(
                ApplicationExceptions.Forbidden.class,
                () -> service.require(workspaceId, userId, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, REQUEST));
        verify(audit)
                .recordDenied(
                        AuditContext.subject(workspaceId, userId, "viewer", REQUEST),
                        AuditAction.WORKSPACE_ACTION,
                        "Workspace",
                        workspaceId);
    }
}
