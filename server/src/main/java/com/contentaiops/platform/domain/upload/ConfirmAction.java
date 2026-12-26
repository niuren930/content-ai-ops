package com.contentaiops.platform.domain.upload;

/** 上传任务确认动作；同一任务只能成功确认一次，重复提交返回首次结果。 */
public enum ConfirmAction {
    /** 以当前文件新建草稿资产并关联文件。 */
    CREATE_ASSET,
    /** 为指定资产追加一个引用当前文件的草稿版本。 */
    APPEND_VERSION,
    /** 将当前文件关联到指定草稿资产。 */
    LINK_EXISTING,
    /** 跳过当前文件，不创建资产或版本。 */
    SKIP
}
