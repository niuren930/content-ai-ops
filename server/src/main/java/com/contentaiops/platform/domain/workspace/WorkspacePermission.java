package com.contentaiops.platform.domain.workspace;

/** 工作空间内可执行的动作。角色到动作的映射由 {@link WorkspaceRole} 维护。 */
public enum WorkspacePermission {
    /** 管理成员：查看成员列表、添加成员。 */
    WORKSPACE_MANAGE_MEMBERS,
    /** 查看工作空间审计事件。 */
    WORKSPACE_VIEW_AUDIT,
    /** 读取工作空间内的资产。 */
    ASSET_READ,
    /** 创建和修改草稿资产。 */
    ASSET_WRITE,
    /** 审核分派给自己的版本，不能审核本人稿件。 */
    ASSET_REVIEW,
    /** 在版本、许可和审核均通过后发布内容。 */
    ASSET_PUBLISH,
    /** 撤回已发布内容。 */
    ASSET_WITHDRAW,
    /** 读取资产文件元数据并下载内容。 */
    FILE_READ,
    /** 上传文件并关联到资产。 */
    FILE_WRITE,
    /** 读取计划、需求、覆盖批次和缺口。 */
    PLAN_READ,
    /** 创建或修改计划与需求，并启用计划。 */
    PLAN_MANAGE,
    /** 按当前计划配置发起覆盖计算。 */
    COVERAGE_RUN,
    /** 读取缺口和制作预占情况。 */
    GAP_READ,
    /** 管理缺口优先级并校验缺口状态。 */
    GAP_MANAGE,
    /** 读取当前权限范围内的制作单、稿件和审核历史。 */
    WORK_ORDER_READ,
    /** 从缺口创建制作单并预占份额。 */
    WORK_ORDER_CREATE,
    /** 接单、拒接并提交本人受派制作单的稿件。 */
    WORK_ORDER_EXECUTE,
    /** 分派、转派、重新分派和发布前取消制作单。 */
    WORK_ORDER_MANAGE,
    /** 逐项审核分派给自己的制作稿件。 */
    WORK_ORDER_REVIEW
}
