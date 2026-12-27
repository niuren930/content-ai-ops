package com.contentaiops.platform.domain.export;

import com.contentaiops.platform.domain.workspace.WorkspacePermission;

/** 业务明细的固定栏目与独立读取权限，未授权栏目整体省略。 */
public enum BusinessSection {
    /** 成员身份和角色仅供成员管理员读取。 */
    MEMBERS("members", WorkspacePermission.WORKSPACE_MANAGE_MEMBERS),
    /** 可见资产。 */
    ASSETS("assets", WorkspacePermission.ASSET_READ),
    /** 可见版本及许可状态。 */
    VERSIONS("assetVersions", WorkspacePermission.ASSET_READ),
    /** 有效关联的文件摘要。 */
    FILES("contentFiles", WorkspacePermission.FILE_READ),
    /** 计划和使用窗口。 */
    PLANS("plans", WorkspacePermission.PLAN_READ),
    /** 需求当前修订。 */
    REQUIREMENTS("requirements", WorkspacePermission.PLAN_READ),
    /** 缺口及预占数量。 */
    GAPS("gaps", WorkspacePermission.GAP_READ),
    /** 制作单当前进展。 */
    ORDERS("workOrders", WorkspacePermission.WORK_ORDER_READ),
    /** 发布清单当前修订。 */
    RELEASES("releases", WorkspacePermission.RELEASE_READ),
    /** 锁定版本与发布项。 */
    ITEMS("releaseItems", WorkspacePermission.RELEASE_READ),
    /** 受控领取记录。 */
    CLAIMS("claims", WorkspacePermission.CLAIM_READ),
    /** 反馈与处置结果。 */
    FEEDBACK("feedbacks", WorkspacePermission.FEEDBACK_READ),
    /** 审计元数据。 */
    AUDIT("auditEvents", WorkspacePermission.WORKSPACE_VIEW_AUDIT);

    /** 导出文件中的固定数组名。 */
    private final String key;
    /** 除导出权限外仍需单独满足的读取权限。 */
    private final WorkspacePermission permission;
    /** 注册栏目及访问要求。 */
    BusinessSection(String key, WorkspacePermission permission) {
        this.key = key;
        this.permission = permission;
    }
    /** 返回稳定栏目名。 */
    public String key() {
        return key;
    }
    /** 返回栏目读取权限。 */
    public WorkspacePermission permission() {
        return permission;
    }
}
