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
 * @param audienceGroups 显式分配的内容受众组
 * @param lockVersion 成员配置并发版本
 */
public record WorkspaceMembership(
        UUID workspaceId,
        UUID userId,
        String username,
        String displayName,
        Set<WorkspaceRole> roles,
        MembershipStatus status,
        Set<String> audienceGroups,
        long lockVersion) {

    public WorkspaceMembership {
        roles = Set.copyOf(roles);
        audienceGroups = normalizeAudiences(audienceGroups);
        if (roles.isEmpty() || lockVersion < 0) {
            throw new IllegalArgumentException("成员必须具有角色，且并发版本不得小于零");
        }
        Objects.requireNonNull(status, "status");
    }

    /** 兼容未配置受众组的旧调用方，默认不授予任何受众组。 */
    public WorkspaceMembership(
            UUID workspaceId,
            UUID userId,
            String username,
            String displayName,
            Set<WorkspaceRole> roles,
            MembershipStatus status,
            long lockVersion) {
        this(workspaceId, userId, username, displayName, roles, status, Set.of(), lockVersion);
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

    /** 只有当成员被显式分配到发布受众时才允许领取该受众内容。 */
    public boolean belongsToAudience(String audience) {
        return audience != null && audienceGroups.contains(audience.trim());
    }

    private static Set<String> normalizeAudiences(Set<String> values) {
        if (values == null) return Set.of();
        if (values.size() > 100) throw new IllegalArgumentException("成员受众组最多 100 项");
        return values.stream()
                .map(value -> value == null ? "" : value.trim())
                .map(value -> {
                    if (value.isEmpty() || value.length() > 160) {
                        throw new IllegalArgumentException("受众组不能为空且不能超过 160 个字符");
                    }
                    if (value.contains(",")) {
                        throw new IllegalArgumentException("受众组标识不能包含逗号");
                    }
                    return value;
                })
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }
}
