package com.contentaiops.platform.domain.file;

/** 文件安全扫描状态。 */
public enum SecurityStatus {
    /** 尚未执行安全扫描。 */
    NOT_SCANNED,
    /** 正在执行安全扫描。 */
    SCANNING,
    /** 扫描通过。 */
    CLEAN,
    /** 扫描发现风险内容。 */
    INFECTED,
    /** 扫描任务超过重试上限仍未完成。 */
    SCAN_FAILED
}
