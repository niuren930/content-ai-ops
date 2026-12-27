package com.contentaiops.platform.domain.command;

/** 已接入通用幂等回执的创建操作，键在同空间、主体及操作内独立。 */
public enum CommandOperation {
    /** 新建草稿资产，不影响上传确认内部创建的其他资产。 */
    ASSET_CREATE,
    /** 创建上传分组容器。 */
    UPLOAD_BATCH_CREATE,
    /** 接收 CSV 并冻结逐行预览。 */
    IMPORT_PREVIEW_CREATE
}
