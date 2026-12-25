package com.contentaiops.platform.application.processing;

import java.time.Duration;

/** 异步处理重试与租约策略。 */
public record ProcessingPolicy(int outboxMaxAttempts, int taskMaxAttempts, Duration taskLease) {
    /** 校验策略参数，避免 Worker 使用无效重试或租约配置。 */
    public ProcessingPolicy {
        if (outboxMaxAttempts < 1) {
            throw new IllegalArgumentException("Outbox 最大尝试次数必须大于 0");
        }
        if (taskMaxAttempts < 1) {
            throw new IllegalArgumentException("处理任务最大尝试次数必须大于 0");
        }
        if (taskLease == null || taskLease.isZero() || taskLease.isNegative()) {
            throw new IllegalArgumentException("任务租约时间必须大于 0");
        }
    }
}
