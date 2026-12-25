package com.contentaiops.platform.workspace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import com.contentaiops.platform.audit.AuditService;
import com.contentaiops.platform.common.ApiExceptions;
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
        WorkspaceMembership membership = new WorkspaceMembership(workspaceId, userId, "alice", "Alice", "ADMIN", "ACTIVE");
        when(repository.findMembership(workspaceId, userId)).thenReturn(Optional.of(membership));

        WorkspaceMembership result = service.require(workspaceId, userId, Set.of("ADMIN"));

        assertEquals("ADMIN", result.roleCode());
    }

    @Test
    void rejectsUserFromAnotherWorkspaceAndAuditsDeniedAccess() {
        UUID workspaceId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        when(repository.findMembership(workspaceId, userId)).thenReturn(Optional.empty());

        assertThrows(ApiExceptions.Forbidden.class, () -> service.require(workspaceId, userId, Set.of("VIEWER")));
        verify(audit).record(workspaceId, userId, userId.toString(), "WORKSPACE_ACCESS", "Workspace", workspaceId, "DENIED");
    }

    @Test
    void rejectsActiveMemberWithWrongRole() {
        UUID workspaceId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        WorkspaceMembership membership = new WorkspaceMembership(workspaceId, userId, "viewer", "Viewer", "VIEWER", "ACTIVE");
        when(repository.findMembership(workspaceId, userId)).thenReturn(Optional.of(membership));

        assertThrows(ApiExceptions.Forbidden.class, () -> service.require(workspaceId, userId, Set.of("ADMIN")));
        verify(audit).record(workspaceId, userId, "viewer", "WORKSPACE_ACTION", "Workspace", workspaceId, "DENIED");
    }
}

