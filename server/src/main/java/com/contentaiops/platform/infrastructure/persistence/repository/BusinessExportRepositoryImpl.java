package com.contentaiops.platform.infrastructure.persistence.repository;

import com.contentaiops.platform.application.port.out.export.BusinessExportRepository;
import com.contentaiops.platform.domain.export.BusinessSection;
import com.contentaiops.platform.domain.export.FileManifestEntry;
import com.contentaiops.platform.domain.export.WorkspaceDataCounts;
import com.contentaiops.platform.infrastructure.mapper.BusinessExportMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.BusinessExportRows;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.stereotype.Repository;

/** 基础业务导出只读持久化适配器。 */
@Repository
public class BusinessExportRepositoryImpl implements BusinessExportRepository {
    private final BusinessExportMapper mapper;

    /** 创建业务导出只读仓储并注入 Mapper。 */
    public BusinessExportRepositoryImpl(BusinessExportMapper mapper) {
        this.mapper = mapper;
    }

    /** 查询工作空间核心对象数量并转换为领域计数对象。 */
    @Override
    public WorkspaceDataCounts counts(UUID workspaceId, UUID actorId) {
        BusinessExportRows.CountRow row = mapper.counts(workspaceId, actorId);
        return new WorkspaceDataCounts(
                row.members,
                row.assets,
                row.assetVersions,
                row.contentFiles,
                row.plans,
                row.releases,
                row.claims,
                row.feedbacks,
                row.auditEvents);
    }

    /** 分页查询可导出文件清单并映射为领域文件摘要条目。 */
    @Override
    public List<FileManifestEntry> fileManifest(UUID workspaceId, UUID actorId, long offset, int limit) {
        return mapper.fileManifest(workspaceId, actorId, offset, limit).stream()
                .map(row -> new FileManifestEntry(
                        row.fileId,
                        row.originalName,
                        row.sizeBytes,
                        row.mimeType,
                        row.sha256,
                        row.uploadStatus,
                        row.securityStatus))
                .toList();
    }

    /** 在同一快照内按权限过滤对象，逐条交付固定字段的业务明细 JSON。 */
    @Override
    public void details(
            UUID workspaceId,
            UUID restrictedActor,
            UUID userId,
            String readScope,
            BusinessSection section,
            Consumer<String> row) {
        mapper.details(
                section,
                workspaceId,
                section == BusinessSection.ORDERS ? userId : restrictedActor,
                readScope,
                result -> row.accept(result.getResultObject()));
    }
}
