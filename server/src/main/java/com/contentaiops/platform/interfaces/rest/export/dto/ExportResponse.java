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
    public static ExportResponse from(BusinessExport export) {
        return new ExportResponse(
                export.workspaceId(),
                export.generatedAt(),
                export.counts(),
                export.fileManifest().stream().map(FileManifest::from).toList(),
                export.fileManifestComplete());
    }

    public record FileManifest(
            UUID fileId,
            String originalName,
            long sizeBytes,
            String mimeType,
            String sha256,
            String uploadStatus,
            String securityStatus) {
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
