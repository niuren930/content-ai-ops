package com.contentaiops.platform.interfaces.rest.upload.dto;

import com.contentaiops.platform.application.upload.UploadBatchDetail;
import java.time.OffsetDateTime;
import java.util.UUID;

/** 上传批次详情响应：批次信息与当前可见任务按状态汇总的数量。 */
public record UploadBatchDetailResponse(
        UUID id,
        UUID createdBy,
        OffsetDateTime createdAt,
        int totalJobs,
        int readyCount,
        int importedCount,
        int failedCount,
        int quarantinedCount,
        int cancelledCount,
        int inFlightCount) {
    /** 将应用层批次详情转换为接口响应。 */
    public static UploadBatchDetailResponse from(UploadBatchDetail detail) {
        return new UploadBatchDetailResponse(
                detail.batch().id(),
                detail.batch().createdBy(),
                detail.batch().createdAt(),
                detail.totalJobs(),
                detail.readyCount(),
                detail.importedCount(),
                detail.failedCount(),
                detail.quarantinedCount(),
                detail.cancelledCount(),
                detail.inFlightCount());
    }
}
