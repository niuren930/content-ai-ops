package com.contentaiops.platform.workspace;

import static org.junit.jupiter.api.Assertions.*;

import com.contentaiops.platform.application.workspace.*;
import com.contentaiops.platform.domain.workspace.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class ContentScopeTest {
    /** 跨空间、跨动作和停用的角色均不能把个人上传任务扩展到整个空间。 */
    @Test
    void uploadScopeFollowsOnlyTheRoleGrantingUpload() {
        UUID ws = UUID.randomUUID();
        UUID actor = UUID.randomUUID();
        var permission = WorkspacePermission.FILE_WRITE;
        for (var scope : CustomRole.Scope.values()) {
            for (boolean enabled : List.of(true, false)) {
                var role = new WorkspaceRole(new CustomRole(
                        ws,
                        UUID.randomUUID(),
                        "素材采集",
                        "",
                        scope,
                        Set.of(permission),
                        enabled,
                        0,
                        java.time.OffsetDateTime.now()));
                var member = new WorkspaceMembership(
                        ws, actor, "user", "成员", Set.of(role, WorkspaceRole.VIEWER), MembershipStatus.ACTIVE, 0);
                var context = new WorkspaceContext(ws, actor, member);
                assertEquals(enabled, member.allows(permission));
                UUID expected = enabled && scope == CustomRole.Scope.WORKSPACE ? null : actor;
                assertEquals(expected, ContentScope.restrictedReader(context, permission));
                assertEquals(expected, ContentScope.restrictedFileWriter(context));
                assertEquals(actor, ContentScope.restrictedWriter(context));
                assertThrows(
                        IllegalArgumentException.class,
                        () -> new WorkspaceMembership(
                                UUID.randomUUID(), actor, "user", "成员", role, MembershipStatus.ACTIVE));
            }
        }
    }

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
