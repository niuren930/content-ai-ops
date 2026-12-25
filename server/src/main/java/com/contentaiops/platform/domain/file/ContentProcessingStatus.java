package com.contentaiops.platform.domain.file;

/** 文件内容解析与处理状态。 */
public enum ContentProcessingStatus {
    /** 内容处理尚未开始。 */
    NOT_STARTED,
    /** 内容处理进行中。 */
    PROCESSING,
    /** 内容处理已完成。 */
    COMPLETED,
    /** 内容处理失败。 */
    FAILED
}
