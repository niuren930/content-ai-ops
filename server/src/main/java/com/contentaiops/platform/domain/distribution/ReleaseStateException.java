package com.contentaiops.platform.domain.distribution;

/** 发布清单、回执、领取或外部副本处置状态不允许当前动作。 */
public class ReleaseStateException extends RuntimeException {
    /** 使用中文领域提示创建发布流转状态异常。 */
    public ReleaseStateException(String message) {
        super(message);
    }
}
