package com.contentaiops.platform.domain.feedback;

/** 反馈处理状态。 */
public enum FeedbackStatus {
    /** 待分流。 */
    OPEN,
    /** 已登记处理方向。 */
    TRIAGED,
    /** 已转修订行动或下一轮需求。 */
    ACTIONED,
    /** 已通过结果或证据关闭。 */
    CLOSED,
    /** 经评审不采纳。 */
    REJECTED
}
