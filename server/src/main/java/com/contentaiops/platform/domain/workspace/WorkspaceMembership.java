package com.contentaiops.platform.domain.workspace;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * 用户在工作空间中的成员关系。
 *
 * @param workspaceId 工作空间 ID
 * @param userId 用户 ID
 * @param username 用户登录名
 * @param displayName 用户展示名称
 * @param roles 明确分配的角色组合
 * @param status 成员状态
 * @param lockVersion 成员配置并发版本
 */
public record WorkspaceMembership(
        UUID workspaceId,
        UUID userId,
        String username,
        String displayName,
        Set<WorkspaceRole> roles,
        MembershipStatus status,
        long lockVersion) {

    public WorkspaceMembership {
        roles = Set.copyOf(roles);
        if (roles.isEmpty() || lockVersion < 0) {
            throw new IllegalArgumentException("成员必须具有角色，且并发版本不得小于零");
        }
        Objects.requireNonNull(status, "status");
    }

    /** 兼容单角色调用方，新增授权使用完整 roles。 */
    public WorkspaceMembership(
            UUID workspaceId,
            UUID userId,
            String username,
            String displayName,
            WorkspaceRole roleCode,
            MembershipStatus status) {
        this(workspaceId, userId, username, displayName, Set.of(roleCode), status, 0L);
    }

    /** 兼容旧响应的主角色，仅用于展示；授权必须使用 allows。 */
    public WorkspaceRole roleCode() {
        return roles.stream().sorted().findFirst().orElseThrow();
    }

    public boolean allows(WorkspacePermission permission) {
        return isActive() && roles.stream().anyMatch(role -> role.allows(permission));
    }

    public boolean isAdministrator() {
        return allows(WorkspacePermission.WORKSPACE_MANAGE_MEMBERS);
    }

    /** 成员是否有效。 */
    public boolean isActive() {
        return status == MembershipStatus.ACTIVE;
    }
}
