package com.contentaiops.platform.application.port.out.workspace;

import com.contentaiops.platform.domain.workspace.MembershipStatus;
import com.contentaiops.platform.domain.workspace.Workspace;
import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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

    /** 按数据库分页查询有效且具备制作执行或审核能力的成员。 */
    List<WorkspaceMembership> findWorkOrderCandidates(UUID workspaceId, long offset, int limit);

    /** 批量查询本空间成员的展示名，避免列表逐条查询。 */
    Map<UUID, String> findUserDisplayNames(UUID workspaceId, Collection<UUID> userIds);

    /** 写入成员关系并返回领域对象。 */
    WorkspaceMembership addMember(
            UUID workspaceId,
            UUID userId,
            String username,
            String displayName,
            Set<WorkspaceRole> roles,
            MembershipStatus status);

    /** 串行化一个空间的成员配置变更，避免并发停用最后两名管理员。 */
    void lockMembershipChanges(UUID workspaceId);

    /** 串行化覆盖资格读取与正式版本资格变更，防止批次保存已过时候选。 */
    void lockQualification(UUID workspaceId);

    long countOtherActiveAdministrators(UUID workspaceId, UUID excludedUserId);

    WorkspaceMembership updateMember(
            UUID workspaceId, UUID userId, Set<WorkspaceRole> roles, MembershipStatus status, long expectedVersion);

    /** 原子替换成员显式受众组并递增成员配置版本。 */
    WorkspaceMembership updateAudiences(UUID workspaceId, UUID userId, Set<String> audiences, long expectedVersion);

    List<WorkspaceMembership> findReviewers(UUID workspaceId, long offset, int limit);
}
