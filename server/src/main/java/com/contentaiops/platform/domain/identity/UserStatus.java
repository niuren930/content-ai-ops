package com.contentaiops.platform.domain.identity;

/** 用户账户状态。 */
public enum UserStatus {
    /** 正常状态，允许登录。 */
    ACTIVE,
    /** 已禁用，不允许登录。 */
    DISABLED
}
