package com.contentaiops.platform.workspace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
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
    void viewerCanReadFilesButCannotWriteThem() {
        assertTrue(WorkspaceRole.VIEWER.allows(WorkspacePermission.FILE_READ));
        assertFalse(WorkspaceRole.VIEWER.allows(WorkspacePermission.FILE_WRITE));
        assertTrue(WorkspaceRole.PRODUCER.allows(WorkspacePermission.FILE_WRITE));
    }
}
