package com.contentaiops.platform.domain.feedback;

/** 反馈处理时间线事件。 */
public enum FeedbackEventType {
    /** 登记反馈。 */
    CREATED,
    /** 登记分流意见。 */
    TRIAGED,
    /** 转为行动或需求。 */
    ACTIONED,
    /** 关闭反馈。 */
    CLOSED,
    /** 不采纳反馈。 */
    REJECTED,
    /** 重开已关闭或不采纳反馈。 */
    REOPENED
}
