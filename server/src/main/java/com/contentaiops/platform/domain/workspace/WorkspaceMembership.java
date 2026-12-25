package com.contentaiops.platform.domain.workspace;

import java.util.UUID;

/** 用户在工作空间中的成员关系。 */
public record WorkspaceMembership(
        UUID workspaceId,
        UUID userId,
        String username,
        String displayName,
        WorkspaceRole roleCode,
        MembershipStatus status) {

    /** 成员是否有效。 */
    public boolean isActive() {
        return status == MembershipStatus.ACTIVE;
    }
}
