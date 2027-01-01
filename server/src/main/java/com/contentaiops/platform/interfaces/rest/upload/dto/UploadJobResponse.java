package com.contentaiops.platform.interfaces.rest.upload.dto;

import com.contentaiops.platform.application.upload.UploadJobDetail;
import com.contentaiops.platform.domain.upload.DuplicateAsset;
import com.contentaiops.platform.domain.upload.UploadJob;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** 上传任务响应：包含状态、预检结果、重复候选与确认结果。 */
public record UploadJobResponse(
        UUID id,
        UUID batchId,
        String status,
        String originalName,
        long sizeBytes,
        String declaredMimeType,
        String detectedMimeType,
        String mimeType,
        String sha256,
        UUID fileId,
        String fileSecurityStatus,
        UUID duplicateFileId,
        List<DuplicateAssetResponse> duplicateAssets,
        String failureCode,
        String failureReason,
        String confirmAction,
        UUID resultAssetId,
        UUID resultVersionId,
        UUID retryOfJobId,
        UUID createdBy,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        long lockVersion,
        /** 本人当前可续传的分片总字节数。 */
        Long receivedPartBytes,
        /** 本人当前可续传任务的总字节数。 */
        Long declaredSizeBytes) {
    /** 将应用层详情转换为接口响应。 */
    public static UploadJobResponse from(UploadJobDetail detail) {
        UploadJob job = detail.job();
        return new UploadJobResponse(
                job.id(),
                job.batchId(),
                job.status().name(),
                job.originalName(),
                job.sizeBytes(),
                job.declaredMimeType(),
                job.detectedMimeType(),
                job.mimeType(),
                job.sha256(),
                job.fileObjectId(),
                detail.fileSecurityStatus(),
                job.duplicateFileId(),
                detail.duplicateAssets().stream()
                        .map(DuplicateAssetResponse::from)
                        .toList(),
                job.failureCode(),
                job.failureReason(),
                job.confirmAction() == null ? null : job.confirmAction().name(),
                job.resultAssetId(),
                job.resultVersionId(),
                job.retryOfJobId(),
                job.createdBy(),
                job.createdAt(),
                job.updatedAt(),
                job.lockVersion(),
                detail.receivedPartBytes(),
                detail.declaredSizeBytes());
    }

    /** 重复候选文件已关联的资产摘要。 */
    public record DuplicateAssetResponse(UUID assetId, String title, String status) {
        /** 将领域资产摘要转换为接口响应。 */
        static DuplicateAssetResponse from(DuplicateAsset asset) {
            return new DuplicateAssetResponse(asset.assetId(), asset.title(), asset.status());
        }
    }
}
