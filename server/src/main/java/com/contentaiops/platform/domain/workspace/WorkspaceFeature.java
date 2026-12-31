package com.contentaiops.platform.domain.workspace;

import java.util.Set;

/** 可单独启用的业务模块。基础内容、文件、成员和审计仍由各自的权限控制。 */
public enum WorkspaceFeature {
    /** 计划、需求、覆盖与缺口。 */
    PLANNING,
    /** 从缺口派单及逐项审核。 */
    WORK_ORDERS,
    /** 发布清单、渠道和受控领取。 */
    DISTRIBUTION,
    /** 反馈采集及处理。 */
    FEEDBACK,
    /** 按当前可读范围导出数据。 */
    EXPORT;

    /** 校验模块组合，避免关闭计划后无法新建制作单或发布清单。 */
    public static boolean valid(Set<WorkspaceFeature> enabled) {
        return enabled.contains(PLANNING) || (!enabled.contains(WORK_ORDERS) && !enabled.contains(DISTRIBUTION));
    }

    /** 空间开关只能收窄角色授权，新增权限时必须明确所属模块。 */
    public static boolean enabledFor(WorkspacePermission permission, Set<WorkspaceFeature> enabled) {
        return switch (permission) {
            case WORKSPACE_MANAGE_MEMBERS,
                    WORKSPACE_VIEW_AUDIT,
                    ASSET_READ,
                    ASSET_WRITE,
                    ASSET_REVIEW,
                    ASSET_PUBLISH,
                    ASSET_WITHDRAW,
                    FILE_READ,
                    FILE_WRITE -> true;
            case PLAN_READ, PLAN_MANAGE, COVERAGE_RUN, GAP_READ, GAP_MANAGE -> enabled.contains(PLANNING);
            case WORK_ORDER_READ, WORK_ORDER_CREATE, WORK_ORDER_EXECUTE, WORK_ORDER_MANAGE, WORK_ORDER_REVIEW -> enabled
                    .contains(WORK_ORDERS);
            case RELEASE_READ, RELEASE_MANAGE, RELEASE_CONTROL, CLAIM_READ, CLAIM_USE -> enabled.contains(DISTRIBUTION);
            case FEEDBACK_CREATE, FEEDBACK_READ, FEEDBACK_MANAGE -> enabled.contains(FEEDBACK);
            case EXPORT_DATA -> enabled.contains(EXPORT);
        };
    }
}
