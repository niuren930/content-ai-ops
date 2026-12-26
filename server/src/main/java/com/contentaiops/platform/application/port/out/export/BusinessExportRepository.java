package com.contentaiops.platform.application.port.out.export;

import com.contentaiops.platform.domain.export.FileManifestEntry;
import com.contentaiops.platform.domain.export.WorkspaceDataCounts;
import java.util.List;
import java.util.UUID;

/** 当前空间业务数量和文件摘要清单的只读导出端口。 */
public interface BusinessExportRepository {
    WorkspaceDataCounts counts(UUID workspaceId);

    List<FileManifestEntry> fileManifest(UUID workspaceId, long offset, int limit);
}
