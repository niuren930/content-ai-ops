package com.contentaiops.platform.workspace;

import static org.junit.jupiter.api.Assertions.*;

import com.contentaiops.platform.application.workspace.*;
import com.contentaiops.platform.domain.workspace.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class ContentScopeTest {
    /** 只有运营、发布和查看角色能跨归属读取，且该范围不赋予领取受众身份。 */
    @Test
    void broadReadScopeNeverGrantsAnAudience() {
        for (WorkspaceRole role : WorkspaceRole.values()) {
            var member = new WorkspaceMembership(
                    UUID.randomUUID(), UUID.randomUUID(), "user", "成员", role, MembershipStatus.ACTIVE);
            assertEquals(
                    Set.of(WorkspaceRole.OPERATOR, WorkspaceRole.PUBLISHER, WorkspaceRole.VIEWER)
                            .contains(role),
                    member.hasBroadReadRole(),
                    role.name());
            assertFalse(member.belongsToAudience("consultants"));
        }
    }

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
