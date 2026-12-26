package com.contentaiops.platform.infrastructure.persistence.repository;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.port.out.file.AssetFileRepository;
import com.contentaiops.platform.domain.file.AssetFile;
import com.contentaiops.platform.domain.file.ContentFile;
import com.contentaiops.platform.domain.file.ContentProcessingStatus;
import com.contentaiops.platform.domain.file.SecurityStatus;
import com.contentaiops.platform.domain.file.UploadStatus;
import com.contentaiops.platform.infrastructure.mapper.AssetFileMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.AssetFileEntity;
import com.contentaiops.platform.infrastructure.persistence.entity.AssetFileRow;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

/** 资产文件关联持久化适配器。 */
@Repository
public class AssetFileRepositoryImpl implements AssetFileRepository {
    private final AssetFileMapper mapper;

    public boolean hasAccessibleAsset(UUID workspaceId, UUID fileId, UUID actorId) {
        return mapper.hasAccessibleAsset(workspaceId, fileId, actorId);
    }

    public boolean isWorkOrderStagingAsset(UUID workspaceId, UUID assetId) {
        return mapper.isWorkOrderStagingAsset(workspaceId, assetId);
    }

    public List<AssetFile> findVisibleByAsset(UUID workspaceId, UUID assetId, UUID actorId, long offset, int limit) {
        return mapper.visibleByAsset(workspaceId, assetId, actorId, offset, limit).stream()
                .map(this::toDomain)
                .toList();
    }

    /** 创建资产文件持久化适配器并注入 Mapper。 */
    public AssetFileRepositoryImpl(AssetFileMapper mapper) {
        this.mapper = mapper;
    }

    /** 幂等建立资产文件关联；并发冲突时返回数据库中的既有关系。 */
    @Override
    public AssetFile createOrGet(AssetFile attachment) {
        AssetFileEntity entity = new AssetFileEntity();
        entity.setId(attachment.attachmentId());
        entity.setWorkspaceId(attachment.workspaceId());
        entity.setAssetId(attachment.assetId());
        entity.setFileObjectId(attachment.fileId());
        entity.setCreatedBy(attachment.createdBy().toString());
        entity.setCreatedAt(attachment.createdAt());
        mapper.insertIgnoreConflict(entity);
        AssetFileRow row = mapper.selectOne(attachment.workspaceId(), attachment.assetId(), attachment.fileId());
        if (row == null) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.FILE_ATTACH_FAILED);
        }
        return toDomain(row);
    }

    /** 按工作空间、资产与文件联合查询关联。 */
    @Override
    public Optional<AssetFile> find(UUID workspaceId, UUID assetId, UUID fileId) {
        return Optional.ofNullable(mapper.selectOne(workspaceId, assetId, fileId))
                .map(this::toDomain);
    }

    /** 按工作空间与资产分页查询关联文件。 */
    @Override
    public List<AssetFile> findByAsset(UUID workspaceId, UUID assetId, long offset, int limit) {
        return mapper.selectPageByAsset(workspaceId, assetId, offset, limit).stream()
                .map(this::toDomain)
                .toList();
    }

    @Override
    public boolean hasActiveAsset(UUID workspaceId, UUID fileId) {
        return mapper.hasActiveAsset(workspaceId, fileId);
    }

    /** 将联表投影还原为领域关联视图。 */
    private AssetFile toDomain(AssetFileRow row) {
        ContentFile file = ContentFile.reconstitute(
                row.getFileId(),
                row.getWorkspaceId(),
                row.getOriginalName(),
                row.getSizeBytes(),
                row.getMimeType(),
                row.getSha256(),
                row.getObjectKey(),
                UploadStatus.valueOf(row.getUploadStatus()),
                SecurityStatus.valueOf(row.getSecurityStatus()),
                ContentProcessingStatus.valueOf(row.getContentProcessingStatus()),
                row.getStorageRevision(),
                row.getFileCreatedAt());
        return new AssetFile(
                row.getAttachmentId(),
                row.getWorkspaceId(),
                row.getAssetId(),
                file,
                UUID.fromString(row.getAttachmentCreatedBy()),
                row.getAttachmentCreatedAt());
    }
}
