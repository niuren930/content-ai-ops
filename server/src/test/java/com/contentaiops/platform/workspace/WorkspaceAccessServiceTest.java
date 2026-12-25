package com.contentaiops.platform.workspace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.common.ApiExceptions;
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

        WorkspaceMembership result = service.require(workspaceId, userId, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS);

        assertEquals(WorkspaceRole.ADMIN, result.roleCode());
    }

    @Test
    void rejectsUserFromAnotherWorkspaceAndAuditsDeniedAccess() {
        UUID workspaceId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        when(repository.findMembership(workspaceId, userId)).thenReturn(Optional.empty());

        assertThrows(
                ApiExceptions.Forbidden.class,
                () -> service.require(workspaceId, userId, WorkspacePermission.ASSET_READ));
        verify(audit)
                .recordDenied(
                        workspaceId, userId, userId.toString(), AuditAction.WORKSPACE_ACCESS, "Workspace", workspaceId);
    }

    @Test
    void rejectsInactiveMember() {
        UUID workspaceId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        WorkspaceMembership membership = new WorkspaceMembership(
                workspaceId, userId, "alice", "Alice", WorkspaceRole.ADMIN, MembershipStatus.DISABLED);
        when(repository.findMembership(workspaceId, userId)).thenReturn(Optional.of(membership));

        assertThrows(
                ApiExceptions.Forbidden.class,
                () -> service.require(workspaceId, userId, WorkspacePermission.ASSET_READ));
    }

    @Test
    void rejectsActiveMemberWithoutPermission() {
        UUID workspaceId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        WorkspaceMembership membership = new WorkspaceMembership(
                workspaceId, userId, "viewer", "Viewer", WorkspaceRole.VIEWER, MembershipStatus.ACTIVE);
        when(repository.findMembership(workspaceId, userId)).thenReturn(Optional.of(membership));

        assertThrows(
                ApiExceptions.Forbidden.class,
                () -> service.require(workspaceId, userId, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS));
        verify(audit)
                .recordDenied(workspaceId, userId, "viewer", AuditAction.WORKSPACE_ACTION, "Workspace", workspaceId);
    }
}
