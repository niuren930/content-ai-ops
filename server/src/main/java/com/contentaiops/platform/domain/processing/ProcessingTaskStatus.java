package com.contentaiops.platform.domain.processing;

/** 异步处理任务状态。 */
public enum ProcessingTaskStatus {
    /** 等待处理。 */
    PENDING,
    /** 正在处理。 */
    PROCESSING,
    /** 处理完成。 */
    COMPLETED,
    /** 超过最大尝试次数后失败。 */
    FAILED
}
