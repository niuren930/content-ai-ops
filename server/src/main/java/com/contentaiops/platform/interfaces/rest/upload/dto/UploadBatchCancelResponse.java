package com.contentaiops.platform.interfaces.rest.upload.dto;

import com.contentaiops.platform.application.upload.UploadBatchCancelResult;
import java.util.UUID;

/** 批次取消响应：本次取消数量、保留已入库数量和原本已取消数量。 */
public record UploadBatchCancelResponse(
        UUID batchId, int totalJobs, int cancelledCount, int importedKeptCount, int alreadyCancelledCount) {
    /** 将应用层批次取消结果转换为接口响应。 */
    public static UploadBatchCancelResponse from(UploadBatchCancelResult result) {
        return new UploadBatchCancelResponse(
                result.batchId(),
                result.totalJobs(),
                result.cancelledCount(),
                result.importedKeptCount(),
                result.alreadyCancelledCount());
    }
}
