package com.contentaiops.platform.infrastructure.persistence.repository;

import com.contentaiops.platform.application.port.out.export.BusinessExportRepository;
import com.contentaiops.platform.domain.export.FileManifestEntry;
import com.contentaiops.platform.domain.export.WorkspaceDataCounts;
import com.contentaiops.platform.infrastructure.mapper.BusinessExportMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.BusinessExportRows;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Repository;

/** 基础业务导出只读持久化适配器。 */
@Repository
public class BusinessExportRepositoryImpl implements BusinessExportRepository {
    private final BusinessExportMapper mapper;

    public BusinessExportRepositoryImpl(BusinessExportMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public WorkspaceDataCounts counts(UUID workspaceId) {
        BusinessExportRows.CountRow row = mapper.counts(workspaceId);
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

    @Override
    public List<FileManifestEntry> fileManifest(UUID workspaceId, long offset, int limit) {
        return mapper.fileManifest(workspaceId, offset, limit).stream()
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
}
