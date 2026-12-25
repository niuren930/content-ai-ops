package com.contentaiops.platform.domain.processing;

/** 事务性 Outbox 事件的中继状态。 */
public enum OutboxStatus {
    /** 等待中继为处理任务。 */
    PENDING,
    /** 已被 Worker 领取。 */
    PROCESSING,
    /** 已成功中继。 */
    PUBLISHED,
    /** 超过最大尝试次数后失败。 */
    FAILED
}
