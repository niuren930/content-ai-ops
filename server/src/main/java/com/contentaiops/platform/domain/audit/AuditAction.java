package com.contentaiops.platform.domain.audit;

/** 审计动作代码。与数据库中保存的字符串一一对应，新增动作时在此登记。 */
public enum AuditAction {
    AUTH_REGISTER,
    AUTH_LOGIN,
    AUTH_LOGOUT,
    WORKSPACE_LIST,
    WORKSPACE_CREATE,
    WORKSPACE_ACCESS,
    WORKSPACE_ACTION,
    MEMBERSHIP_LIST,
    MEMBERSHIP_ADD,
    ASSET_LIST,
    ASSET_CREATE,
    ASSET_READ,
    ASSET_UPDATE,
    ASSET_PUBLISH,
    ASSET_WITHDRAW
}
