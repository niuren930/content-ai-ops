package com.contentaiops.platform.workspace;

import static org.junit.jupiter.api.Assertions.*;

import com.contentaiops.platform.application.workspace.*;
import com.contentaiops.platform.domain.workspace.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class ContentScopeTest {
    @Test
    void globalReadDoesNotExpandTheScopeOfASeparateProducerWriteRole() {
        UUID workspaceId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        for (WorkspaceRole reader : Set.of(WorkspaceRole.VIEWER, WorkspaceRole.PUBLISHER)) {
            var context = new WorkspaceContext(
                    workspaceId,
                    actorId,
                    new WorkspaceMembership(
                            workspaceId,
                            actorId,
                            "user",
                            "User",
                            Set.of(reader, WorkspaceRole.PRODUCER),
                            MembershipStatus.ACTIVE,
                            0));
            assertNull(ContentScope.restrictedActor(context));
            assertEquals(actorId, ContentScope.restrictedWriter(context));
        }
    }
}
