package com.contentaiops.platform.application.port.out.workspace;

import com.contentaiops.platform.domain.workspace.MembershipStatus;
import com.contentaiops.platform.domain.workspace.Workspace;
import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 工作空间和成员关系持久化端口。
 *
 * <p>多租户约束：按 ID 定位成员关系时必须同时携带 workspaceId 与 userId。
 */
public interface WorkspaceRepository {
    Workspace create(String name, String timezone, UUID actorUserId);

    List<Workspace> findForUser(UUID userId, long offset, int limit);

    Optional<Workspace> findById(UUID id);

    Optional<WorkspaceMembership> findMembership(UUID workspaceId, UUID userId);

    List<WorkspaceMembership> findMembers(UUID workspaceId, long offset, int limit);

    WorkspaceMembership addMember(
            UUID workspaceId,
            UUID userId,
            String username,
            String displayName,
            WorkspaceRole role,
            MembershipStatus status);
}
