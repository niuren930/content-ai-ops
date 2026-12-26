package com.contentaiops.platform.workspace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.contentaiops.platform.domain.workspace.MembershipStatus;
import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class WorkspaceRoleTest {
    @Test
    void parsesRoleCaseInsensitively() {
        assertEquals(WorkspaceRole.ADMIN, WorkspaceRole.parse(" admin ").orElseThrow());
    }

    @Test
    void rejectsUnknownRole() {
        assertTrue(WorkspaceRole.parse("not-a-role").isEmpty());
    }

    @Test
    void administrativeIdentityDoesNotGrantContentOrPublicationRights() {
        for (WorkspaceRole role : Set.of(WorkspaceRole.OWNER, WorkspaceRole.ADMIN)) {
            assertTrue(role.allows(WorkspacePermission.WORKSPACE_MANAGE_MEMBERS));
            assertFalse(role.allows(WorkspacePermission.FILE_READ));
            assertFalse(role.allows(WorkspacePermission.ASSET_READ));
            assertFalse(role.allows(WorkspacePermission.ASSET_PUBLISH));
        }
        assertFalse(WorkspaceRole.PRODUCER.allows(WorkspacePermission.ASSET_PUBLISH));
        assertFalse(WorkspaceRole.OPERATOR.allows(WorkspacePermission.ASSET_WITHDRAW));
        assertTrue(WorkspaceRole.PUBLISHER.allows(WorkspacePermission.ASSET_WITHDRAW));
        assertFalse(WorkspaceRole.CONSUMER.allows(WorkspacePermission.FILE_READ));
    }

    @Test
    void grantsOnlyExplicitBusinessRolesAndDisablingMembershipRevokesAllActions() {
        UUID workspaceId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Set<WorkspaceRole> roles = Set.of(WorkspaceRole.OWNER, WorkspaceRole.OPERATOR);
        WorkspaceMembership active =
                new WorkspaceMembership(workspaceId, userId, "alice", "Alice", roles, MembershipStatus.ACTIVE, 0L);
        WorkspaceMembership disabled =
                new WorkspaceMembership(workspaceId, userId, "alice", "Alice", roles, MembershipStatus.DISABLED, 1L);
        assertTrue(active.allows(WorkspacePermission.FILE_WRITE));
        assertFalse(active.allows(WorkspacePermission.ASSET_PUBLISH));
        assertFalse(disabled.allows(WorkspacePermission.FILE_WRITE));
        assertFalse(disabled.isAdministrator());
    }

    @Test
    void viewerCanReadFilesButCannotWriteThem() {
        assertTrue(WorkspaceRole.VIEWER.allows(WorkspacePermission.FILE_READ));
        assertFalse(WorkspaceRole.VIEWER.allows(WorkspacePermission.FILE_WRITE));
        assertTrue(WorkspaceRole.PRODUCER.allows(WorkspacePermission.FILE_WRITE));
    }
}
