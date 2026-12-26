package com.contentaiops.platform.domain.importing;

/** 导入任务状态：预览待确认、已确认并锁定逐行结果。 */
public enum ImportJobStatus {
    /** 已解析 CSV 并生成逐行预览，等待用户确认。 */
    PREVIEW,
    /** 已确认并写入逐行结果与对账汇总，不再接受新的写入。 */
    CONFIRMED
}
