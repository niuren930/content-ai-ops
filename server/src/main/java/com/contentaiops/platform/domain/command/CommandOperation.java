package com.contentaiops.platform.domain.command;

/** 已接入通用幂等回执的创建操作，键在同空间、主体及操作内独立。 */
public enum CommandOperation {
    /** 新建草稿资产，不影响上传确认内部创建的其他资产。 */
    ASSET_CREATE,
    /** 创建上传分组容器。 */
    UPLOAD_BATCH_CREATE,
    /** 接收 CSV 并冻结逐行预览。 */
    IMPORT_PREVIEW_CREATE,
    /** 确认一次预览。 */
    REPORT_GENERATE,
    /** 导出指定报告版本。 */
    REPORT_EXPORT,
    /** 定向分享报告。 */
    REPORT_SHARE,
    /** 确认预检过的行业规则变更。 */
    INDUSTRY_CHANGE
}
