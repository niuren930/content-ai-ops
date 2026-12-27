package com.contentaiops.platform.application.file;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.domain.file.ContentFile;

/** 统一下载安全门槛，同时保留各入口的错误提示。授权和文件归属由用例独立校验。 */
public enum FileDownloadPolicy {
    /** 资产文件和精确版本下载。 */
    ASSET(ErrorMessages.FILE_QUARANTINED, ErrorMessages.FILE_SCAN_FAILED_BLOCKED, ErrorMessages.FILE_SECURITY_PENDING),
    /** 制作单稿件和受控领取文件下载。 */
    DELIVERY("隔离文件不能下载", "安全检查失败的文件不能下载", "文件仍在安全扫描中");

    /** 已隔离文件的拒绝提示。 */
    private final String quarantined;
    /** 扫描失败的拒绝提示。 */
    private final String failed;
    /** 扫描尚未完成的冲突提示。 */
    private final String pending;

    /** 绑定当前入口对外提供的三类提示。 */
    FileDownloadPolicy(String quarantined, String failed, String pending) {
        this.quarantined = quarantined;
        this.failed = failed;
        this.pending = pending;
    }

    /** 仅允许扫描通过的文件继续下载，风险和失败返回禁止访问，未完成返回冲突。 */
    public void requireClean(ContentFile file) {
        if (file.lifecycleStatus() != com.contentaiops.platform.domain.file.FileLifecycleStatus.ACTIVE)
            throw new ApplicationExceptions.Conflict("文件已归档或物理清理，不能下载");
        switch (file.securityStatus()) {
            case CLEAN -> {}
            case INFECTED -> throw new ApplicationExceptions.Forbidden(quarantined);
            case SCAN_FAILED -> throw new ApplicationExceptions.Forbidden(failed);
            default -> throw new ApplicationExceptions.Conflict(pending);
        }
    }
}
