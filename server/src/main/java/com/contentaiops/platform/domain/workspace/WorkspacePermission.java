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
    WORK_ORDER_REVIEW,
    /** 读取发布清单、渠道回执、领取与外部副本处置记录。 */
    RELEASE_READ,
    /** 创建发布清单并追加不可变修订。 */
    RELEASE_MANAGE,
    /** 锁定清单、录入回执、开放、关闭、撤回并处置外部副本。 */
    RELEASE_CONTROL,
    /** 读取自己或权限范围内的受控领取记录。 */
    CLAIM_READ,
    /** 在开放窗口内领取内容、查看、下载并确认使用。 */
    CLAIM_USE,
    /** 提交绑定版本、清单或领取场景的使用反馈。 */
    FEEDBACK_CREATE,
    /** 读取反馈与处置历史，内容使用者仅能读取本人反馈。 */
    FEEDBACK_READ,
    /** 对反馈分流、转行动、转下一轮需求、关闭、不采纳或重开。 */
    FEEDBACK_MANAGE,
    /** 导出当前权限范围内的业务摘要、业务明细和文件摘要清单。 */
    EXPORT_DATA
}
