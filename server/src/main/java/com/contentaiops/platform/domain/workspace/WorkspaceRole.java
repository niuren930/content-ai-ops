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
public enum WorkspaceRole {
    /** 所有者：管理成员和审计元数据，内容权限须另外分配业务角色。 */
    OWNER(
            WorkspacePermission.WORKSPACE_MANAGE_MEMBERS,
            WorkspacePermission.WORKSPACE_VIEW_AUDIT,
            WorkspacePermission.EXPORT_DATA),
    /** 管理员：管理成员和审计元数据，无默认正文访问权。 */
    ADMIN(
            WorkspacePermission.WORKSPACE_MANAGE_MEMBERS,
            WorkspacePermission.WORKSPACE_VIEW_AUDIT,
            WorkspacePermission.EXPORT_DATA),
    /** 运营人员，可读写资产与文件。 */
    OPERATOR(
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
            WorkspacePermission.EXPORT_DATA),
    /** 制作人员，可读写资产与文件。 */
    PRODUCER(
            WorkspacePermission.ASSET_READ,
            WorkspacePermission.ASSET_WRITE,
            WorkspacePermission.FILE_READ,
            WorkspacePermission.FILE_WRITE,
            WorkspacePermission.WORK_ORDER_READ,
            WorkspacePermission.WORK_ORDER_EXECUTE),
    /** 审核人员，可读取资产与文件。 */
    REVIEWER(
            WorkspacePermission.ASSET_READ,
            WorkspacePermission.FILE_READ,
            WorkspacePermission.ASSET_REVIEW,
            WorkspacePermission.WORK_ORDER_READ,
            WorkspacePermission.WORK_ORDER_REVIEW),
    /** 发布负责人，发布与撤回权限独立于制作权限。 */
    PUBLISHER(
            WorkspacePermission.ASSET_READ,
            WorkspacePermission.FILE_READ,
            WorkspacePermission.ASSET_PUBLISH,
            WorkspacePermission.ASSET_WITHDRAW,
            WorkspacePermission.WORK_ORDER_READ,
            WorkspacePermission.RELEASE_READ,
            WorkspacePermission.RELEASE_CONTROL,
            WorkspacePermission.CLAIM_READ,
            WorkspacePermission.FEEDBACK_READ,
            WorkspacePermission.EXPORT_DATA),
    /** 内容使用者；通过后续受控领取入口访问，不授予后台原文件读取权。 */
    CONSUMER(
            WorkspacePermission.CLAIM_READ,
            WorkspacePermission.CLAIM_USE,
            WorkspacePermission.FEEDBACK_CREATE,
            WorkspacePermission.FEEDBACK_READ),
    /** 只读成员，可读取资产与文件。 */
    VIEWER(
            WorkspacePermission.ASSET_READ,
            WorkspacePermission.FILE_READ,
            WorkspacePermission.PLAN_READ,
            WorkspacePermission.GAP_READ,
            WorkspacePermission.WORK_ORDER_READ,
            WorkspacePermission.RELEASE_READ,
            WorkspacePermission.CLAIM_READ,
            WorkspacePermission.FEEDBACK_READ,
            WorkspacePermission.EXPORT_DATA);

    private final Set<WorkspacePermission> permissions;

    /** 使用权限列表构造角色。 */
    WorkspaceRole(WorkspacePermission... permissions) {
        this.permissions = Set.copyOf(Arrays.asList(permissions));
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
        // 去空白并转大写入标准枚举名，非法值按无法识别处理
        try {
            return Optional.of(value.trim().toUpperCase(Locale.ROOT)).map(WorkspaceRole::valueOf);
        } catch (IllegalArgumentException exception) {
            return Optional.empty();
        }
    }

    /** 从数据库代码还原角色，未知代码视为数据损坏并抛出异常。 */
    public static WorkspaceRole fromDatabase(String value) {
        // 无法识别的数据库角色代码视为数据损坏，抛出非法状态异常
        return parse(value).orElseThrow(() -> new IllegalStateException(DomainMessages.unknownWorkspaceRole(value)));
    }
}
