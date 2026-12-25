package com.contentaiops.platform.workspace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;

class WorkspaceRoleTest {
    @Test
    void parsesRoleCaseInsensitively() {
        assertEquals(WorkspaceRole.ADMIN, WorkspaceRole.parse(" admin ").orElseThrow());
    }

    @Test
    void rejectsUnknownRole() {
        assertTrue(WorkspaceRole.parse("not-a-role").isEmpty());
    }
}
