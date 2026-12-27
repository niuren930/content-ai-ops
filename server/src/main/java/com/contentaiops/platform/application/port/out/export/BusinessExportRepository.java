package com.contentaiops.platform.application.port.out.export;

import com.contentaiops.platform.domain.export.FileManifestEntry;
import com.contentaiops.platform.domain.export.WorkspaceDataCounts;
import java.util.List;
import java.util.UUID;

/** 当前空间业务数量和文件摘要清单的只读导出端口。 */
public interface BusinessExportRepository {
    /** 统计指定工作空间的成员、资产、计划、发布与反馈等基础业务数量。 */
    WorkspaceDataCounts counts(UUID workspaceId, UUID actorId);

    /** 分页查询工作空间文件摘要清单，仅包含文件元数据与 SHA-256，不暴露内部存储键。 */
    List<FileManifestEntry> fileManifest(UUID workspaceId, UUID actorId, long offset, int limit);
}
