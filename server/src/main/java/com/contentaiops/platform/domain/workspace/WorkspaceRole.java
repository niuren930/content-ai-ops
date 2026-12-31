package com.contentaiops.platform.domain.workspace;

import com.contentaiops.platform.domain.DomainMessages;
import java.util.Arrays;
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
public final class WorkspaceRole implements Comparable<WorkspaceRole> {
    /** 所有者：管理成员和审计元数据，内容权限须另外分配业务角色。 */
    public static final WorkspaceRole OWNER = new WorkspaceRole(
            "OWNER",
            WorkspacePermission.WORKSPACE_MANAGE_MEMBERS,
            WorkspacePermission.WORKSPACE_VIEW_AUDIT,
            WorkspacePermission.EXPORT_DATA);
    /** 管理员：管理成员和审计元数据，无默认正文访问权。 */
    public static final WorkspaceRole ADMIN = new WorkspaceRole(
            "ADMIN",
            WorkspacePermission.WORKSPACE_MANAGE_MEMBERS,
            WorkspacePermission.WORKSPACE_VIEW_AUDIT,
            WorkspacePermission.EXPORT_DATA);
    /** 运营人员，可读写资产与文件。 */
    public static final WorkspaceRole OPERATOR = new WorkspaceRole(
            "OPERATOR",
            WorkspacePermission.ASSET_READ,
            WorkspacePermission.ASSET_WRITE,
            WorkspacePermission.FILE_READ,
            WorkspacePermission.FILE_WRITE,
            WorkspacePermission.PLAN_READ,
            WorkspacePermission.PLAN_MANAGE,
            WorkspacePermission.COVERAGE_RUN,
            WorkspacePermission.GAP_READ,
            WorkspacePermission.GAP_MANAGE,
            WorkspacePermission.WORK_ORDER_READ,
            WorkspacePermission.WORK_ORDER_CREATE,
            WorkspacePermission.WORK_ORDER_MANAGE,
            WorkspacePermission.RELEASE_READ,
            WorkspacePermission.RELEASE_MANAGE,
            WorkspacePermission.CLAIM_READ,
            WorkspacePermission.FEEDBACK_CREATE,
            WorkspacePermission.FEEDBACK_READ,
            WorkspacePermission.FEEDBACK_MANAGE,
            WorkspacePermission.EXPORT_DATA);
    /** 制作人员，可读写资产与文件。 */
    public static final WorkspaceRole PRODUCER = new WorkspaceRole(
            "PRODUCER",
            WorkspacePermission.ASSET_READ,
            WorkspacePermission.ASSET_WRITE,
            WorkspacePermission.FILE_READ,
            WorkspacePermission.FILE_WRITE,
            WorkspacePermission.WORK_ORDER_READ,
            WorkspacePermission.WORK_ORDER_EXECUTE);
    /** 审核人员，可读取资产与文件。 */
    public static final WorkspaceRole REVIEWER = new WorkspaceRole(
            "REVIEWER",
            WorkspacePermission.ASSET_READ,
            WorkspacePermission.FILE_READ,
            WorkspacePermission.ASSET_REVIEW,
            WorkspacePermission.WORK_ORDER_READ,
            WorkspacePermission.WORK_ORDER_REVIEW);
    /** 发布负责人，发布与撤回权限独立于制作权限。 */
    public static final WorkspaceRole PUBLISHER = new WorkspaceRole(
            "PUBLISHER",
            WorkspacePermission.ASSET_READ,
            WorkspacePermission.FILE_READ,
            WorkspacePermission.ASSET_PUBLISH,
            WorkspacePermission.ASSET_WITHDRAW,
            WorkspacePermission.WORK_ORDER_READ,
            WorkspacePermission.RELEASE_READ,
            WorkspacePermission.RELEASE_CONTROL,
            WorkspacePermission.CLAIM_READ,
            WorkspacePermission.FEEDBACK_READ,
            WorkspacePermission.EXPORT_DATA);
    /** 内容使用者；通过后续受控领取入口访问，不授予后台原文件读取权。 */
    public static final WorkspaceRole CONSUMER = new WorkspaceRole(
            "CONSUMER",
            WorkspacePermission.CLAIM_READ,
            WorkspacePermission.CLAIM_USE,
            WorkspacePermission.FEEDBACK_CREATE,
            WorkspacePermission.FEEDBACK_READ);
    /** 只读成员，可读取资产与文件。 */
    public static final WorkspaceRole VIEWER = new WorkspaceRole(
            "VIEWER",
            WorkspacePermission.ASSET_READ,
            WorkspacePermission.FILE_READ,
            WorkspacePermission.PLAN_READ,
            WorkspacePermission.GAP_READ,
            WorkspacePermission.WORK_ORDER_READ,
            WorkspacePermission.RELEASE_READ,
            WorkspacePermission.CLAIM_READ,
            WorkspacePermission.FEEDBACK_READ,
            WorkspacePermission.EXPORT_DATA);

    /** 固定顺序保证历史成员的主角色不变。 */
    private static final java.util.List<WorkspaceRole> BUILT_INS =
            java.util.List.of(OWNER, ADMIN, OPERATOR, PRODUCER, REVIEWER, PUBLISHER, CONSUMER, VIEWER);
    /** 稳定的协议代码，显示名称不能用于授权。 */
    private final String code;
    /** 自定义角色绑定当前空间的授权快照，内置角色为空。 */
    private final CustomRole definition;
    /** 该角色启用时授予的操作集合。 */
    private final Set<WorkspacePermission> permissions;

    /** 内置角色只能在领域内声明。 */
    private WorkspaceRole(String code, WorkspacePermission... permissions) {
        this.code = code;
        this.definition = null;
        this.permissions = Set.copyOf(Arrays.asList(permissions));
    }

    /** 自定义角色只能由服务端读取的定义还原，停用后保留关联。 */
    public WorkspaceRole(CustomRole definition) {
        this.definition = definition;
        this.code = definition.code();
        this.permissions = definition.enabled() ? definition.permissions() : Set.of();
    }

    /** 获取同一空间的角色定义。 */
    public CustomRole definition() {
        return definition;
    }
    /** 返回稳定代码，用于接口和持久化。 */
    public String name() {
        return code;
    }
    /** 只列出全局内置角色，自定义角色绝不能放入全局缓存。 */
    public static WorkspaceRole[] values() {
        return BUILT_INS.toArray(WorkspaceRole[]::new);
    }
    /** 自定义角色排在内置角色之后，同类按不可变代码排序。 */
    @Override
    public int compareTo(WorkspaceRole other) {
        if (definition == null)
            return other.definition == null ? Integer.compare(BUILT_INS.indexOf(this), BUILT_INS.indexOf(other)) : -1;
        return other.definition == null ? 1 : code.compareTo(other.code);
    }

    /** 用不可变代码判定角色身份，编辑名称不会改变成员关联。 */
    @Override
    public boolean equals(Object other) {
        return other instanceof WorkspaceRole role && code.equals(role.code);
    }
    /** 哈希使用角色代码。 */
    @Override
    public int hashCode() {
        return code.hashCode();
    }

    /** 判断该角色是否拥有指定权限。 */
    public boolean allows(WorkspacePermission permission) {
        return permissions.contains(permission);
    }

    /** 返回拥有指定权限的全部角色。 */
    public static Set<WorkspaceRole> withPermission(WorkspacePermission permission) {
        // 扫描全部角色，收集拥有该权限的角色集合
        return Arrays.stream(values()).filter(role -> role.allows(permission)).collect(Collectors.toUnmodifiableSet());
    }

    /** 解析角色代码，忽略大小写与首尾空白；无法识别时返回空。 */
    public static Optional<WorkspaceRole> parse(String value) {
        // 空值直接视为无法识别
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        String code = value.trim().toUpperCase(Locale.ROOT);
        return BUILT_INS.stream().filter(role -> role.name().equals(code)).findFirst();
    }

    /** 自定义角色只能匹配当前空间查出的目录。 */
    public static Optional<WorkspaceRole> resolve(String code, java.util.List<CustomRole> catalog) {
        return parse(code).or(() -> catalog.stream()
                .filter(role -> role.code().equals(code))
                .findFirst()
                .map(WorkspaceRole::new));
    }

    /** 从数据库代码还原角色，未知代码视为数据损坏并抛出异常。 */
    public static WorkspaceRole fromDatabase(String value) {
        // 无法识别的数据库角色代码视为数据损坏，抛出非法状态异常
        return parse(value).orElseThrow(() -> new IllegalStateException(DomainMessages.unknownWorkspaceRole(value)));
    }
}
