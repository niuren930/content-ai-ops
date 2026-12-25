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
    /** 创建工作空间并建立创建者的所有者成员关系。 */
    Workspace create(String name, String timezone, UUID actorUserId);

    /** 按用户 ID 分页查询可访问的工作空间。 */
    List<Workspace> findForUser(UUID userId, long offset, int limit);

    /** 按工作空间 ID 查询工作空间。 */
    Optional<Workspace> findById(UUID id);

    /** 按工作空间与用户 ID 查询成员关系。 */
    Optional<WorkspaceMembership> findMembership(UUID workspaceId, UUID userId);

    /** 按工作空间分页查询成员列表。 */
    List<WorkspaceMembership> findMembers(UUID workspaceId, long offset, int limit);

    /** 写入成员关系并返回领域对象。 */
    WorkspaceMembership addMember(
            UUID workspaceId,
            UUID userId,
            String username,
            String displayName,
            WorkspaceRole role,
            MembershipStatus status);
}
