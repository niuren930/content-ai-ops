package com.contentaiops.platform.workspace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.common.ApiExceptions;
import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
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
    void allowsActiveMemberWithAllowedRole() {
        UUID workspaceId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        WorkspaceMembership membership = new WorkspaceMembership(workspaceId, userId, "alice", "Alice", WorkspaceRole.ADMIN, "ACTIVE");
        when(repository.findMembership(workspaceId, userId)).thenReturn(Optional.of(membership));

        WorkspaceMembership result = service.require(workspaceId, userId, Set.of(WorkspaceRole.ADMIN));

        assertEquals(WorkspaceRole.ADMIN, result.roleCode());
    }

    @Test
    void rejectsUserFromAnotherWorkspaceAndAuditsDeniedAccess() {
        UUID workspaceId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        when(repository.findMembership(workspaceId, userId)).thenReturn(Optional.empty());

        assertThrows(ApiExceptions.Forbidden.class, () -> service.require(workspaceId, userId, Set.of(WorkspaceRole.VIEWER)));
        verify(audit).recordDenied(workspaceId, userId, userId.toString(), "WORKSPACE_ACCESS", "Workspace", workspaceId);
    }

    @Test
    void rejectsActiveMemberWithWrongRole() {
        UUID workspaceId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        WorkspaceMembership membership = new WorkspaceMembership(workspaceId, userId, "viewer", "Viewer", WorkspaceRole.VIEWER, "ACTIVE");
        when(repository.findMembership(workspaceId, userId)).thenReturn(Optional.of(membership));

        assertThrows(ApiExceptions.Forbidden.class, () -> service.require(workspaceId, userId, Set.of(WorkspaceRole.ADMIN)));
        verify(audit).recordDenied(workspaceId, userId, "viewer", "WORKSPACE_ACTION", "Workspace", workspaceId);
    }
}

