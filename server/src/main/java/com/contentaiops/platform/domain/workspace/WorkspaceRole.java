package com.contentaiops.platform.domain.workspace;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 工作空间成员角色。
 *
 * <p>权限矩阵集中在此处维护：新增资源类型时只需在 {@link WorkspacePermission} 登记权限，
 * 再在对应角色上声明，无需在各应用服务里复制角色集合。
 */
public enum WorkspaceRole {
    OWNER(EnumSet.allOf(WorkspacePermission.class)),
    ADMIN(
            WorkspacePermission.WORKSPACE_MANAGE_MEMBERS,
            WorkspacePermission.WORKSPACE_VIEW_AUDIT,
            WorkspacePermission.ASSET_READ,
            WorkspacePermission.ASSET_WRITE),
    OPERATOR(WorkspacePermission.ASSET_READ, WorkspacePermission.ASSET_WRITE),
    PRODUCER(WorkspacePermission.ASSET_READ, WorkspacePermission.ASSET_WRITE),
    REVIEWER(WorkspacePermission.ASSET_READ),
    VIEWER(WorkspacePermission.ASSET_READ);

    private final Set<WorkspacePermission> permissions;

    WorkspaceRole(WorkspacePermission... permissions) {
        this.permissions = Set.copyOf(Arrays.asList(permissions));
    }

    WorkspaceRole(Set<WorkspacePermission> permissions) {
        this.permissions = Set.copyOf(permissions);
    }

    /** 判断该角色是否拥有指定权限。 */
    public boolean allows(WorkspacePermission permission) {
        return permissions.contains(permission);
    }

    /** 返回拥有指定权限的全部角色。 */
    public static Set<WorkspaceRole> withPermission(WorkspacePermission permission) {
        return Arrays.stream(values()).filter(role -> role.allows(permission)).collect(Collectors.toUnmodifiableSet());
    }

    /** 解析角色代码，忽略大小写与首尾空白；无法识别时返回空。 */
    public static Optional<WorkspaceRole> parse(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(value.trim().toUpperCase(Locale.ROOT)).map(WorkspaceRole::valueOf);
        } catch (IllegalArgumentException exception) {
            return Optional.empty();
        }
    }

    /** 从数据库代码还原角色，未知代码视为数据损坏并抛出异常。 */
    public static WorkspaceRole fromDatabase(String value) {
        return parse(value).orElseThrow(() -> new IllegalStateException("Unknown workspace role: " + value));
    }
}
