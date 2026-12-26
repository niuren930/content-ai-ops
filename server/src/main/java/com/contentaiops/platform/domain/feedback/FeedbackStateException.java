package com.contentaiops.platform.domain.feedback;

/** 反馈当前状态不允许目标动作。 */
public class FeedbackStateException extends RuntimeException {
    public FeedbackStateException(String message) {
        super(message);
    }
}
