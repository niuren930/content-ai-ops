package com.contentaiops.platform.interfaces.rest.export.dto;

import com.contentaiops.platform.application.export.BusinessExport;
import com.contentaiops.platform.domain.export.FileManifestEntry;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 基础业务导出摘要响应。 */
public record ExportResponse(
        UUID workspaceId,
        OffsetDateTime generatedAt,
        Map<String, Long> counts,
        List<FileManifest> fileManifest,
        boolean fileManifestComplete) {
    /** 将应用层业务导出摘要转换为 REST 响应 DTO。 */
    public static ExportResponse from(BusinessExport export) {
        return new ExportResponse(
                export.workspaceId(),
                export.generatedAt(),
                export.counts(),
                export.fileManifest().stream().map(FileManifest::from).toList(),
                export.fileManifestComplete());
    }

    /** 文件清单响应条目，仅包含文件元数据与摘要，不暴露内部存储键。 */
    public record FileManifest(
            UUID fileId,
            String originalName,
            long sizeBytes,
            String mimeType,
            String sha256,
            String uploadStatus,
            String securityStatus) {
        /** 将领域文件清单条目转换为响应条目。 */
        public static FileManifest from(FileManifestEntry entry) {
            return new FileManifest(
                    entry.fileId(),
                    entry.originalName(),
                    entry.sizeBytes(),
                    entry.mimeType(),
                    entry.sha256(),
                    entry.uploadStatus(),
                    entry.securityStatus());
        }
    }
}
