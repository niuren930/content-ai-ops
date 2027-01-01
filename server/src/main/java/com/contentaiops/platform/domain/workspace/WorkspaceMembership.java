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
 * @param deniedPermissions 成员显式拒绝项，与空间开关分开保存
 * @param enabledFeatures 当前工作空间开启的功能快照
 * @param lockVersion 成员配置并发版本
 * @param unitId 本空间内的组织归属，未分配时为空，不参与授权
 */
public record WorkspaceMembership(
        UUID workspaceId,
        UUID userId,
        String username,
        String displayName,
        Set<WorkspaceRole> roles,
        MembershipStatus status,
        Set<String> audienceGroups,
        Set<WorkspacePermission> deniedPermissions,
        long lockVersion,
        Set<WorkspaceFeature> enabledFeatures,
        UUID unitId) {
    /** 未载入组织归属时沿用原有授权边界。 */
    public WorkspaceMembership(
            UUID workspaceId,
            UUID userId,
            String username,
            String displayName,
            Set<WorkspaceRole> roles,
            MembershipStatus status,
            Set<String> audienceGroups,
            Set<WorkspacePermission> deniedPermissions,
            long lockVersion,
            Set<WorkspaceFeature> enabledFeatures) {
        this(
                workspaceId,
                userId,
                username,
                displayName,
                roles,
                status,
                audienceGroups,
                deniedPermissions,
                lockVersion,
                enabledFeatures,
                null);
    }

    /** 兼容未附带空间快照的成员配置，历史空间默认开放全部模块。 */
    public WorkspaceMembership(
            UUID workspaceId,
            UUID userId,
            String username,
            String displayName,
            Set<WorkspaceRole> roles,
            MembershipStatus status,
            Set<String> audienceGroups,
            Set<WorkspacePermission> deniedPermissions,
            long lockVersion) {
        this(
                workspaceId,
                userId,
                username,
                displayName,
                roles,
                status,
                audienceGroups,
                deniedPermissions,
                lockVersion,
                WorkspaceMode.ENTERPRISE.defaults());
    }

    /** 复制角色集合为不可变集合、规范化受众组，并校验至少分配一个角色、状态非空且并发版本非负。 */
    public WorkspaceMembership {
        // 复制角色集合并规范化受众组，随后校验角色非空与并发版本非负
        roles = Set.copyOf(roles);
        if (roles.stream()
                .anyMatch(role -> role.definition() != null
                        && !workspaceId.equals(role.definition().workspaceId())))
            throw new IllegalArgumentException("不能分配其他空间的角色");
        enabledFeatures = Set.copyOf(enabledFeatures);
        deniedPermissions = deniedPermissions == null ? Set.of() : Set.copyOf(deniedPermissions);
        audienceGroups = normalizeAudiences(audienceGroups);
        if (roles.isEmpty() || lockVersion < 0) {
            throw new IllegalArgumentException("成员必须具有角色，且并发版本不得小于零");
        }
        Objects.requireNonNull(status, "status");
    }

    /** 兼容没有显式拒绝配置的历史成员，默认拒绝集合为空。 */
    public WorkspaceMembership(
            UUID workspaceId,
            UUID userId,
            String username,
            String displayName,
            Set<WorkspaceRole> roles,
            MembershipStatus status,
            Set<String> audienceGroups,
            long lockVersion) {
        this(workspaceId, userId, username, displayName, roles, status, audienceGroups, Set.of(), lockVersion);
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

    /** 判断有效成员是否通过任一已分配角色拥有指定权限。 */
    public boolean allows(WorkspacePermission permission) {
        // 停用成员不具备任何权限；有效成员需至少有一个角色授予该权限
        return isActive()
                && WorkspaceFeature.enabledFor(permission, enabledFeatures)
                && !deniedPermissions.contains(permission)
                && roles.stream().anyMatch(role -> role.allows(permission));
    }

    /** 判断成员是否拥有管理成员权限，即具备工作空间管理员能力。 */
    public boolean isAdministrator() {
        // 管理员能力由成员管理权限推导，不依赖固定角色名称
        return allows(WorkspacePermission.WORKSPACE_MANAGE_MEMBERS);
    }

    /** 已授权的运营、发布或查看角色可跨归属读取内容、领取和反馈，仍须单独校验用例权限和领取受众。 */
    public boolean hasBroadReadRole() {
        return roles.contains(WorkspaceRole.OPERATOR)
                || roles.contains(WorkspaceRole.PUBLISHER)
                || roles.contains(WorkspaceRole.VIEWER);
    }

    /** 范围只随同一角色授予的操作生效，宽读取和窄写入不叠加为宽写入。 */
    public boolean workspaceGrant(WorkspacePermission permission) {
        return allows(permission)
                && roles.stream()
                        .anyMatch(role -> role.definition() != null
                                && role.definition().scope() == CustomRole.Scope.WORKSPACE
                                && role.allows(permission));
    }

    /** 内置的空间读角色沿用历史规则，自定义角色按读取对象分别判断。 */
    public boolean broadRead(WorkspacePermission permission) {
        // 保留内置「制作人 + 只读负责人」查看团队上传任务的能力。
        // 仅由自定义角色授予的操作不借用其他内置角色的读取范围。
        return workspaceGrant(permission)
                || (hasBroadReadRole()
                        && allows(permission)
                        && roles.stream().anyMatch(role -> role.definition() == null && role.allows(permission)));
    }

    /** 区分读取全部任务与仅查看自己受派任务。 */
    public boolean allOrders() {
        return roles.contains(WorkspaceRole.OPERATOR)
                || roles.contains(WorkspaceRole.VIEWER)
                || workspaceGrant(WorkspacePermission.WORK_ORDER_READ);
    }

    /** 只有运营或明确获得相应空间写权限者可以处理他人的内容。 */
    public boolean broadWrite(WorkspacePermission permission) {
        return roles.contains(WorkspaceRole.OPERATOR) || workspaceGrant(permission);
    }

    /** 成员是否有效。 */
    public boolean isActive() {
        return status == MembershipStatus.ACTIVE;
    }

    /** 只有当成员被显式分配到发布受众时才允许领取该受众内容。 */
    public boolean belongsToAudience(String audience) {
        // 受众匹配前去除首尾空白，只有显式分配才返回 true
        return audience != null && audienceGroups.contains(audience.trim());
    }

    /** 统计基线只纳入可自行查看且可领取的在组成员，后续访问仍按当前授权判断。 */
    public boolean expectedRecipient(String audience) {
        return belongsToAudience(audience)
                && allows(WorkspacePermission.CLAIM_READ)
                && allows(WorkspacePermission.CLAIM_USE);
    }

    /** 单成员受众组数量上限，单人和批量分配共用。 */
    static final int MAX_AUDIENCES = 100;

    /** 规范化成员受众组：空值返回空集合，最多 100 项，单项去空白后非空、不超过 160 字符且不能含逗号。 */
    static Set<String> normalizeAudiences(Set<String> values) {
        if (values == null) return Set.of();
        // 限制受众组数量
        if (values.size() > MAX_AUDIENCES) throw new IllegalArgumentException("成员受众组最多 100 项");
        return values.stream()
                .map(value -> value == null ? "" : value.trim())
                .map(value -> {
                    // 受众组标识不能为空且长度受限
                    if (value.isEmpty() || value.length() > 160) {
                        throw new IllegalArgumentException("受众组不能为空且不能超过 160 个字符");
                    }
                    // 逗号会破坏持久化分隔格式，禁止出现在受众组标识中
                    if (value.contains(",")) {
                        throw new IllegalArgumentException("受众组标识不能包含逗号");
                    }
                    return value;
                })
                // 去除首尾空白并收集为不可变集合
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }
}
