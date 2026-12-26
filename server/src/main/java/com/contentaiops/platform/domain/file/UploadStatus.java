package com.contentaiops.platform.domain.file;

/** 文件对象上传状态。 */
public enum UploadStatus {
    /** 文件内容已经完整写入存储。 */
    UPLOADED,
    /** 已通过明确的元数据确认进入资产版本登记。 */
    IMPORTED
}
