package com.contentaiops.platform.workspace;

import java.util.UUID;

public record WorkspaceMembership(UUID workspaceId, UUID userId, String username, String displayName, String roleCode,
        String status) {
}

