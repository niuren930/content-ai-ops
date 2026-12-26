package com.contentaiops.platform.application.export;

import com.contentaiops.platform.domain.export.FileManifestEntry;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 当前权限过滤后的基础业务导出摘要。 */
public record BusinessExport(
        UUID workspaceId,
        OffsetDateTime generatedAt,
        Map<String, Long> counts,
        List<FileManifestEntry> fileManifest,
        boolean fileManifestComplete) {}
