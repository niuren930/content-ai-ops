package com.contentaiops.platform.domain.workspace;

import java.time.OffsetDateTime;
import java.util.Set;
import java.util.UUID;

/**
 * 工作空间业务角色。成员管理权由内置管理员持有，防止通过改角色破坏最后管理员约束。
 * @param workspaceId 所属空间
 * @param id 不随改名变化的标识
 * @param name 成员可见的角色名
 * @param description 工作职责
 * @param scope 本角色内操作的数据范围
 * @param permissions 授予的操作
 * @param enabled 停用不删除分配关系
 * @param lockVersion 配置版本
 * @param updatedAt 最近修改时间，旧邀请须复核
 */
public record CustomRole(
        UUID workspaceId,
        UUID id,
        String name,
        String description,
        Scope scope,
        Set<WorkspacePermission> permissions,
        boolean enabled,
        long lockVersion,
        OffsetDateTime updatedAt) {
    /** 与已有对象归属、受派关系对应，范围不能绕过审核和领取规则。 */
    public enum Scope {
        /** 本人创建、提交、领取或受派。 */
        RELATED,
        /** 当前空间中的获授权数据。 */
        WORKSPACE
    }

    /** 可按归属或分派限制的权限。其余能力本身面向整个空间。 */
    public static final Set<WorkspacePermission> RELATED = Set.of(
            WorkspacePermission.ASSET_READ,
            WorkspacePermission.ASSET_WRITE,
            WorkspacePermission.FILE_READ,
            WorkspacePermission.FILE_WRITE,
            WorkspacePermission.ASSET_REVIEW,
            WorkspacePermission.WORK_ORDER_READ,
            WorkspacePermission.WORK_ORDER_EXECUTE,
            WorkspacePermission.WORK_ORDER_REVIEW,
            WorkspacePermission.CLAIM_READ,
            WorkspacePermission.CLAIM_USE,
            WorkspacePermission.FEEDBACK_READ,
            WorkspacePermission.FEEDBACK_CREATE);

    /** 保留系统角色名，避免用同名业务角色混淆管理身份。 */
    private static final Set<String> RESERVED =
            Set.of("空间所有者", "所有者", "管理员", "运营负责人", "制作人", "审核人", "发布负责人", "内容使用者", "只读负责人");

    /** 校验可授予的动作与范围；从数据库还原时也执行相同约束。 */
    public CustomRole {
        name = name.strip();
        description = description == null ? "" : description.strip();
        permissions = Set.copyOf(permissions);
        validateDefinition(name, description, scope, permissions);
    }

    /** 模板和持久化角色共用定义约束，无需为未创建的角色伪造空间标识。 */
    static void validateDefinition(String name, String description, Scope scope, Set<WorkspacePermission> permissions) {
        if (name.isBlank()
                || name.length() > 64
                || description.length() > 240
                || name.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("请输入有效的角色名称和说明");
        if (RESERVED.contains(name) || WorkspaceRole.parse(name).isPresent() || name.regionMatches(true, 0, "R_", 0, 2))
            throw new IllegalArgumentException("不能使用内置角色名或保留代码");
        if (scope == null
                || permissions.isEmpty()
                || permissions.contains(WorkspacePermission.WORKSPACE_MANAGE_MEMBERS))
            throw new IllegalArgumentException("至少选择一项业务权限，成员管理仅限内置管理员");
        if (scope == Scope.RELATED && !RELATED.containsAll(permissions))
            throw new IllegalArgumentException("所选操作需要整个空间的数据范围");
    }

    /** 协议代码与角色名称分离，成员和邀请始终引用稳定标识。 */
    public String code() {
        return "R_" + id;
    }
}
