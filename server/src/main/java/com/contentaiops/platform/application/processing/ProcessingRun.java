package com.contentaiops.platform.application.processing;

/** 单轮处理循环执行结果。 */
public record ProcessingRun(boolean relayedOutbox, boolean processedTask) {
    /** 是否执行了任何工作。 */
    public boolean didWork() {
        return relayedOutbox || processedTask;
    }
}
