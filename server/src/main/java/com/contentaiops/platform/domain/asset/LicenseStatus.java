package com.contentaiops.platform.domain.asset;

/** 内容版本来源许可的核验状态。 */
public enum LicenseStatus {
    /** 未核验：尚未确认来源许可声明。 */
    UNKNOWN,
    /** 已核验：来源与许可范围核验通过，可用于发布判断。 */
    VERIFIED,
    /** 已拒绝：许可核验不通过，不允许作为当前版本发布使用。 */
    DENIED,
    /** 已撤销：许可被撤销，不可重新放行，须创建新版本。 */
    REVOKED
}
