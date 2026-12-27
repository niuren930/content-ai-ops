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

    @Test
    void planningAndWorkOrderDutiesRemainSeparatedByRole() {
        assertFalse(WorkspaceRole.ADMIN.allows(WorkspacePermission.PLAN_READ));
        assertFalse(WorkspaceRole.ADMIN.allows(WorkspacePermission.WORK_ORDER_READ));
        assertTrue(WorkspaceRole.OPERATOR.allows(WorkspacePermission.PLAN_MANAGE));
        assertTrue(WorkspaceRole.OPERATOR.allows(WorkspacePermission.WORK_ORDER_CREATE));
        assertFalse(WorkspaceRole.OPERATOR.allows(WorkspacePermission.WORK_ORDER_REVIEW));
        assertTrue(WorkspaceRole.PRODUCER.allows(WorkspacePermission.WORK_ORDER_EXECUTE));
        assertFalse(WorkspaceRole.PRODUCER.allows(WorkspacePermission.WORK_ORDER_REVIEW));
        assertTrue(WorkspaceRole.REVIEWER.allows(WorkspacePermission.WORK_ORDER_REVIEW));
        assertFalse(WorkspaceRole.REVIEWER.allows(WorkspacePermission.WORK_ORDER_EXECUTE));
        assertTrue(WorkspaceRole.PUBLISHER.allows(WorkspacePermission.ASSET_PUBLISH));
        assertFalse(WorkspaceRole.PUBLISHER.allows(WorkspacePermission.WORK_ORDER_EXECUTE));
        assertTrue(WorkspaceRole.VIEWER.allows(WorkspacePermission.PLAN_READ));
        assertFalse(WorkspaceRole.VIEWER.allows(WorkspacePermission.PLAN_MANAGE));
    }

    @Test
    void releaseClaimFeedbackAndExportDutiesStaySeparated() {
        assertTrue(WorkspaceRole.OPERATOR.allows(WorkspacePermission.RELEASE_MANAGE));
        assertFalse(WorkspaceRole.OPERATOR.allows(WorkspacePermission.RELEASE_CONTROL));
        assertTrue(WorkspaceRole.PUBLISHER.allows(WorkspacePermission.RELEASE_CONTROL));
        assertFalse(WorkspaceRole.PUBLISHER.allows(WorkspacePermission.FEEDBACK_MANAGE));
        assertTrue(WorkspaceRole.CONSUMER.allows(WorkspacePermission.CLAIM_USE));
        assertFalse(WorkspaceRole.CONSUMER.allows(WorkspacePermission.FILE_READ));
        assertFalse(WorkspaceRole.ADMIN.allows(WorkspacePermission.RELEASE_READ));
        assertTrue(WorkspaceRole.ADMIN.allows(WorkspacePermission.EXPORT_DATA));
    }

    @Test
    void consumerMustBeExplicitlyAssignedToReleaseAudience() {
        WorkspaceMembership membership = new WorkspaceMembership(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "consultant",
                "顾问",
                Set.of(WorkspaceRole.CONSUMER),
                MembershipStatus.ACTIVE,
                Set.of("consultants-east"),
                0L);
        assertTrue(membership.belongsToAudience("consultants-east"));
        assertFalse(membership.belongsToAudience("internal"));
    }
    /** 显式拒绝在 OWNER、业务和只读角色叠加时仍然优先，未拒绝操作保留。 */
    @org.junit.jupiter.api.Test
    void explicitDenialWinsAcrossCombinedRoles() {
        var member = new com.contentaiops.platform.domain.workspace.WorkspaceMembership(
                java.util.UUID.randomUUID(),
                java.util.UUID.randomUUID(),
                "member",
                "成员",
                java.util.Set.of(WorkspaceRole.OWNER, WorkspaceRole.PRODUCER, WorkspaceRole.VIEWER),
                com.contentaiops.platform.domain.workspace.MembershipStatus.ACTIVE,
                java.util.Set.of(),
                java.util.Set.of(WorkspacePermission.FILE_READ),
                0);
        org.junit.jupiter.api.Assertions.assertFalse(member.allows(WorkspacePermission.FILE_READ));
        org.junit.jupiter.api.Assertions.assertTrue(member.allows(WorkspacePermission.FILE_WRITE));
        org.junit.jupiter.api.Assertions.assertTrue(member.isAdministrator());
    }
}
