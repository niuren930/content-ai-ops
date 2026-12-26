package com.contentaiops.platform.application.upload;

import java.util.UUID;

/** 批次取消结果：记录本次新取消、保留已入库和原本已取消的任务数量，用于幂等对账。 */
public record UploadBatchCancelResult(
        UUID batchId, int totalJobs, int cancelledCount, int importedKeptCount, int alreadyCancelledCount) {}
