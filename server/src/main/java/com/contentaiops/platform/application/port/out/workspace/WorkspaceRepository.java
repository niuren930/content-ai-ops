package com.contentaiops.platform.application.port.out.workspace;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.contentaiops.platform.domain.workspace.Workspace;
import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;

/** 工作空间和成员关系持久化端口。 */
public interface WorkspaceRepository {
    Workspace create(String name, String timezone, UUID actorUserId);

    List<Workspace> findForUser(UUID userId);

    Optional<Workspace> findById(UUID id);

    Optional<WorkspaceMembership> findMembership(UUID workspaceId, UUID userId);

    List<WorkspaceMembership> findMembers(UUID workspaceId);

    WorkspaceMembership addMember(UUID workspaceId, UUID userId, String username, String displayName,
            WorkspaceRole role);
}
