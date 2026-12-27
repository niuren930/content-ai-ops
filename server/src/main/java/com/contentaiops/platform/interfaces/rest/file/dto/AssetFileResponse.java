package com.contentaiops.platform.interfaces.rest.file.dto;

import com.contentaiops.platform.domain.file.AssetFile;
import java.time.OffsetDateTime;
import java.util.UUID;

/** 资产关联文件响应 DTO，不暴露内部存储对象键。 */
public record AssetFileResponse(
        UUID workspaceId,
        UUID assetId,
        UUID fileId,
        String originalName,
        long sizeBytes,
        String mimeType,
        String sha256,
        String uploadStatus,
        String securityStatus,
        String contentProcessingStatus,
        int storageRevision,
        String lifecycleStatus,
        long lockVersion,
        OffsetDateTime createdAt) {
    /** 将领域关联视图转换为 REST 响应。 */
    public static AssetFileResponse from(AssetFile attachment) {
        var file = attachment.file();
        return new AssetFileResponse(
                attachment.workspaceId(),
                attachment.assetId(),
                file.id(),
                file.originalName(),
                file.sizeBytes(),
                file.mimeType(),
                file.sha256(),
                file.uploadStatus().name(),
                file.securityStatus().name(),
                file.contentProcessingStatus().name(),
                file.storageRevision(),
                file.lifecycleStatus().name(),
                file.lockVersion(),
                attachment.createdAt());
    }
}
