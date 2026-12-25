package com.contentaiops.platform.domain.workspace;

import com.contentaiops.platform.domain.DomainMessages;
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
    /** 所有者，拥有工作空间内的全部权限。 */
    OWNER(EnumSet.allOf(WorkspacePermission.class)),
    /** 管理员，可管理成员、查看审计并读写资产与文件。 */
    ADMIN(
            WorkspacePermission.WORKSPACE_MANAGE_MEMBERS,
            WorkspacePermission.WORKSPACE_VIEW_AUDIT,
            WorkspacePermission.ASSET_READ,
            WorkspacePermission.ASSET_WRITE,
            WorkspacePermission.FILE_READ,
            WorkspacePermission.FILE_WRITE),
    /** 运营人员，可读写资产与文件。 */
    OPERATOR(
            WorkspacePermission.ASSET_READ,
            WorkspacePermission.ASSET_WRITE,
            WorkspacePermission.FILE_READ,
            WorkspacePermission.FILE_WRITE),
    /** 制作人员，可读写资产与文件。 */
    PRODUCER(
            WorkspacePermission.ASSET_READ,
            WorkspacePermission.ASSET_WRITE,
            WorkspacePermission.FILE_READ,
            WorkspacePermission.FILE_WRITE),
    /** 审核人员，可读取资产与文件。 */
    REVIEWER(WorkspacePermission.ASSET_READ, WorkspacePermission.FILE_READ),
    /** 只读成员，可读取资产与文件。 */
    VIEWER(WorkspacePermission.ASSET_READ, WorkspacePermission.FILE_READ);

    private final Set<WorkspacePermission> permissions;

    /** 使用权限列表构造角色。 */
    WorkspaceRole(WorkspacePermission... permissions) {
        this.permissions = Set.copyOf(Arrays.asList(permissions));
    }

    /** 使用权限集合构造角色，便于 OWNER 一次性声明全部权限。 */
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
        return parse(value).orElseThrow(() -> new IllegalStateException(DomainMessages.unknownWorkspaceRole(value)));
    }
}
