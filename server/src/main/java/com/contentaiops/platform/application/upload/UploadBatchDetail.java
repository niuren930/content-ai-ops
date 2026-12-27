package com.contentaiops.platform.application.upload;

import com.contentaiops.platform.domain.upload.UploadBatch;
import com.contentaiops.platform.domain.upload.UploadJob;
import java.util.List;

/** 上传批次详情：批次信息与当前可见任务按状态汇总的数量。 */
public record UploadBatchDetail(
        UploadBatch batch,
        int totalJobs,
        int readyCount,
        int importedCount,
        int failedCount,
        int quarantinedCount,
        int cancelledCount,
        int inFlightCount) {
    /** 根据批次内任务列表按状态统计数量，供批次详情和取消前展示。 */
    public static UploadBatchDetail from(UploadBatch batch, List<UploadJob> jobs) {
        int ready = 0;
        int inFlight = 0;
        int imported = 0;
        int failed = 0;
        int quarantined = 0;
        int cancelled = 0;
        for (UploadJob job : jobs) {
            switch (job.status()) {
                case READY_FOR_CONFIRM -> ready++;
                case IMPORTED -> imported++;
                case FAILED -> failed++;
                case QUARANTINED -> quarantined++;
                case CANCELLED -> cancelled++;
                default -> inFlight++;
            }
        }
        return new UploadBatchDetail(batch, jobs.size(), ready, imported, failed, quarantined, cancelled, inFlight);
    }
}
