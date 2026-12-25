package com.contentaiops.platform.workspace;

import java.util.UUID;

/** 用户在某个工作空间中的角色和状态。 */
public record WorkspaceMembership(UUID workspaceId, UUID userId, String username, String displayName,
        WorkspaceRole roleCode, String status) {
}

