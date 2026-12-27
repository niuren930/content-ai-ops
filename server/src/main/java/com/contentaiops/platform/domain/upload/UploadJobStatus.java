package com.contentaiops.platform.domain.upload;

/** 上传任务状态；上传与预检同步完成，仅持久化对外可见的待确认与终态结果。 */
public enum UploadJobStatus {
    /** 已登记但尚未开始传输。 */
    QUEUED,
    /** 替换文件重试已登记，原尝试保持失败历史。 */
    RETRYING,
    /** 传输已开始，尚未收到完整文件。 */
    UPLOADING,
    /** 服务端已完整暂存文件。 */
    UPLOADED,
    /** 正在执行服务端内容预检。 */
    CHECKING,
    /** 预检通过，等待用户确认新建资产、追加版本、关联资产或跳过。 */
    READY_FOR_CONFIRM,
    /** 已确认进入资产登记流程。 */
    IMPORTED,
    /** 上传或预检失败，可查看具体原因。 */
    FAILED,
    /** 预检发现加密、类型不一致等风险，已隔离等待处置。 */
    QUARANTINED,
    /** 用户跳过或取消，不进入资产登记。 */
    CANCELLED
}
