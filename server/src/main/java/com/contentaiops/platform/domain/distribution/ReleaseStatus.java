package com.contentaiops.platform.domain.distribution;

/** 发布清单生命周期状态。 */
public enum ReleaseStatus {
    /** 草稿，可追加不可变修订。 */
    DRAFT,
    /** 已锁定当前修订，可录入和核验渠道回执。 */
    LOCKED,
    /** 已开放，目标受众可在窗口内领取。 */
    OPEN,
    /** 已关闭，不再允许新领取和下载。 */
    CLOSED,
    /** 已撤回，清单、领取和外部副本均须失效或处置。 */
    INVALIDATED
}
