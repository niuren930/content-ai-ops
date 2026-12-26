package com.contentaiops.platform.interfaces.rest.upload.dto;

import com.contentaiops.platform.domain.upload.UploadBatch;
import java.time.OffsetDateTime;
import java.util.UUID;

/** 上传批次响应。 */
public record UploadBatchResponse(UUID id, UUID createdBy, OffsetDateTime createdAt) {
    /** 将领域批次转换为接口响应。 */
    public static UploadBatchResponse from(UploadBatch batch) {
        return new UploadBatchResponse(batch.id(), batch.createdBy(), batch.createdAt());
    }
}
