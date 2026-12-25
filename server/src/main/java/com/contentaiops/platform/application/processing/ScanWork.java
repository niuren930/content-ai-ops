package com.contentaiops.platform.application.processing;

import com.contentaiops.platform.domain.file.ContentFile;
import com.contentaiops.platform.domain.processing.ProcessingTask;
import java.util.Objects;

/** 已领取并进入 SCANNING 状态的文件扫描工作单元。 */
public record ScanWork(ProcessingTask task, ContentFile file) {
    /** 校验任务与文件存在。 */
    public ScanWork {
        Objects.requireNonNull(task, "task");
        Objects.requireNonNull(file, "file");
    }
}
