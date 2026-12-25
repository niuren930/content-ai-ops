package com.contentaiops.platform.domain.workspace;

/** 工作空间内可执行的动作。角色到动作的映射由 {@link WorkspaceRole} 维护。 */
public enum WorkspacePermission {
    /** 管理成员：查看成员列表、添加成员。 */
    WORKSPACE_MANAGE_MEMBERS,
    /** 查看工作空间审计事件。 */
    WORKSPACE_VIEW_AUDIT,
    /** 读取资产。 */
    ASSET_READ,
    /** 创建、修改资产。 */
    ASSET_WRITE
}
