package com.contentaiops.platform.domain.audit;

/** 审计动作代码。与数据库中保存的字符串一一对应，新增动作时在此登记。 */
public enum AuditAction {
    /** 用户注册。 */
    AUTH_REGISTER,
    /** 用户登录。 */
    AUTH_LOGIN,
    /** 用户登出。 */
    AUTH_LOGOUT,
    /** 查询可访问的工作空间列表。 */
    WORKSPACE_LIST,
    /** 创建工作空间。 */
    WORKSPACE_CREATE,
    /** 非工作空间有效成员访问被拒绝。 */
    WORKSPACE_ACCESS,
    /** 工作空间成员权限不足导致操作被拒绝。 */
    WORKSPACE_ACTION,
    /** 查询工作空间成员列表。 */
    MEMBERSHIP_LIST,
    /** 添加工作空间成员。 */
    MEMBERSHIP_ADD,
    /** 修改成员角色或有效状态。 */
    MEMBERSHIP_UPDATE,
    /** 查询资产列表。 */
    ASSET_LIST,
    /** 创建资产。 */
    ASSET_CREATE,
    /** 读取单个资产。 */
    ASSET_READ,
    /** 更新资产信息。 */
    ASSET_UPDATE,
    /** 发布资产。 */
    ASSET_PUBLISH,
    /** 下架资产。 */
    ASSET_WITHDRAW,
    VERSION_CREATE,
    VERSION_SUBMIT,
    VERSION_REVIEW,
    LICENSE_VERIFY,
    VERSION_PUBLISH,
    VERSION_WITHDRAW,
    /** 上传文件并关联到资产。 */
    FILE_UPLOAD,
    /** 查询资产关联文件列表。 */
    FILE_LIST,
    /** 下载文件内容。 */
    FILE_DOWNLOAD,
    /** 完成文件恶意内容扫描。 */
    FILE_SECURITY_SCAN
}
