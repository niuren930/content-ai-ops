package com.contentaiops.platform.domain.importing;

/** 导入行确认结果状态，和导入任务汇总计数一一对应。 */
public enum ImportRowResult {
    /** 尚未确认。 */
    PENDING,
    /** 已新建草稿资产与草稿版本并关联文件。 */
    CREATED,
    /** 已向目标资产追加草稿版本并关联文件。 */
    APPENDED,
    /** 已将文件关联到已有草稿资产。 */
    LINKED,
    /** 用户跳过该行。 */
    SKIPPED,
    /** 已写入草稿，但缺少来源或许可证据，不能对外发布。 */
    PENDING_EVIDENCE,
    /** 校验或执行失败。 */
    FAILED
}
