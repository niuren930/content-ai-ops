package com.contentaiops.platform.domain.workspace;

/** 成员状态。 */
public enum MembershipStatus {
    /** 正常成员，参与工作空间权限校验。 */
    ACTIVE,
    /** 已停用成员，不再拥有工作空间权限。 */
    DISABLED
}
