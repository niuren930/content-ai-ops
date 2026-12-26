package com.contentaiops.platform.domain.distribution;

/** 发布清单、回执、领取或外部副本处置状态不允许当前动作。 */
public class ReleaseStateException extends RuntimeException {
    public ReleaseStateException(String message) {
        super(message);
    }
}
