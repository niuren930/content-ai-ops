package com.contentaiops.platform.application.port.out.workspace;

import com.contentaiops.platform.domain.workspace.CustomRole;
import com.contentaiops.platform.domain.workspace.MembershipStatus;
import com.contentaiops.platform.domain.workspace.Workspace;
import com.contentaiops.platform.domain.workspace.WorkspaceFeature;
import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspaceMode;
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
    /** 读取同空间定义供权限计算和角色管理。 */
    List<CustomRole> customRoles(UUID workspaceId);
    /** 预期版本为空时新建，否则按乐观锁修改。 */
    void saveRole(CustomRole role, Long expectedVersion);
    /** 仅移除未被使用的角色。 */
    void deleteRole(UUID workspaceId, UUID roleId, long version);

    /** 创建工作空间并建立创建者的所有者成员关系。 */
    default Workspace create(String name, String timezone, UUID actorUserId) {
        return create(name, timezone, actorUserId, WorkspaceMode.ENTERPRISE, false);
    }

    /** 按预设创建，只有显式选择时才追加制作人角色。 */
    default Workspace create(
            String name, String timezone, UUID actorUserId, WorkspaceMode mode, boolean joinAsProducer) {
        return create(name, timezone, actorUserId, mode, joinAsProducer, mode.defaults(), null);
    }

    /** 在初次写入时保存实际模块和场景，避免创建后再次改写设置版本。 */
    Workspace create(
            String name,
            String timezone,
            UUID actorUserId,
            WorkspaceMode mode,
            boolean joinAsProducer,
            Set<WorkspaceFeature> features,
            String templateCode);

    /** 按空间版本更新模式和开关，不变更任何成员配置。 */
    Workspace updateFeatures(
            UUID workspaceId, WorkspaceMode mode, Set<WorkspaceFeature> features, UUID actorId, long version);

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

    /** 写入成员关系并返回领域对象，空间内成员重复时抛出业务冲突。 */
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

    /** 统计除指定用户外仍处于有效状态的管理员数量，用于保护最后一名管理员。 */
    long countOtherActiveAdministrators(UUID workspaceId, UUID excludedUserId);

    /** 按乐观锁版本号更新成员角色与状态；版本冲突时抛出业务异常。 */
    WorkspaceMembership updateMember(
            UUID workspaceId, UUID userId, Set<WorkspaceRole> roles, MembershipStatus status, long expectedVersion);

    /** 在调用方成员配置事务内替换显式拒绝集合；配置版本由同一事务的 updateMember 递增。 */
    void replaceDeniedPermissions(
            UUID workspaceId,
            UUID userId,
            Set<com.contentaiops.platform.domain.workspace.WorkspacePermission> permissions);

    /** 供计划表单查询空间中使用过且仍有成员的组名，不返回人员或人数。 */
    List<String> audienceNames(UUID workspaceId, String query, int limit);

    /** 只修改指定受众关系并校验版本，调用方持有空间成员变更锁。 */
    void changeAudience(UUID workspaceId, UUID userId, String audience, boolean add, long expectedVersion);

    /** 原子替换成员显式受众组并递增成员配置版本。 */
    WorkspaceMembership updateAudiences(UUID workspaceId, UUID userId, Set<String> audiences, long expectedVersion);

    /** 分页查询本空间有效且具备审核能力的成员，供版本送审选择审核人。 */
    List<WorkspaceMembership> findReviewers(UUID workspaceId, long offset, int limit);
}
