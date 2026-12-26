package com.contentaiops.platform.domain.feedback;

/** 反馈转出的后续动作类型。 */
public enum FeedbackActionType {
    /** 对现有资产发起修订行动。 */
    REVISION,
    /** 转为下一轮计划的需求草稿。 */
    NEXT_ROUND,
    /** 记录不采纳或无需变更的结论。 */
    NO_ACTION
}
