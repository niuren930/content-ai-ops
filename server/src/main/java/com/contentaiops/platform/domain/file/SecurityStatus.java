package com.contentaiops.platform.domain.file;

/** 文件安全扫描状态。 */
public enum SecurityStatus {
    /** 尚未执行安全扫描。 */
    NOT_SCANNED,
    /** 扫描通过。 */
    CLEAN,
    /** 扫描发现风险内容。 */
    INFECTED
}
