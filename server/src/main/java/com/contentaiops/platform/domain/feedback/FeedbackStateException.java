package com.contentaiops.platform.domain.feedback;

/** 反馈当前状态不允许目标动作。 */
public class FeedbackStateException extends RuntimeException {
    /** 使用中文状态流转提示创建反馈状态异常。 */
    public FeedbackStateException(String message) {
        super(message);
    }
}
