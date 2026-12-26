package com.contentaiops.platform.domain.export;

import java.util.UUID;

/** 文件导出摘要清单项，不包含内部对象键或存储路径。 */
public record FileManifestEntry(
        UUID fileId,
        String originalName,
        long sizeBytes,
        String mimeType,
        String sha256,
        String uploadStatus,
        String securityStatus) {}
