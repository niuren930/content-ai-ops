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
    FILE_WRITE
}
