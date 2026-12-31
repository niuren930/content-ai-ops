package com.contentaiops.platform.infrastructure.persistence.repository;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.port.out.file.ContentFileRepository;
import com.contentaiops.platform.domain.file.ContentFile;
import com.contentaiops.platform.domain.file.ContentProcessingStatus;
import com.contentaiops.platform.domain.file.FileLifecycleStatus;
import com.contentaiops.platform.domain.file.SecurityStatus;
import com.contentaiops.platform.domain.file.UploadStatus;
import com.contentaiops.platform.infrastructure.mapper.ContentFileMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.ContentFileEntity;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

/** 文件对象持久化适配器，使用数据库唯一键保证工作空间内摘要去重。 */
@Repository
public class ContentFileRepositoryImpl implements ContentFileRepository {
    private final ContentFileMapper mapper;
    private final com.contentaiops.platform.infrastructure.mapper.WorkspaceMapper workspaces;

    /** 引用创建先取空间锁，再取文件锁，保持与生命周期变更一致的顺序。 */
    @Override
    public void lockForUse(UUID workspaceId, UUID fileId) {
        workspaces.lockQualification(workspaceId);
        if (mapper.lockForUse(workspaceId, fileId) == null)
            throw new ApplicationExceptions.NotFound(ErrorMessages.FILE_NOT_FOUND);
    }

    /** 将状态为 UPLOADED 的文件对象标记为已导入。 */
    @Override
    public void markImported(UUID workspaceId, UUID fileId) {
        if (mapper.markImported(workspaceId, fileId) == 0) {
            var current = findById(workspaceId, fileId)
                    .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.FILE_NOT_FOUND));
            if (current.lifecycleStatus() != FileLifecycleStatus.ACTIVE
                    || current.uploadStatus() != UploadStatus.IMPORTED)
                throw new ApplicationExceptions.Conflict("文件已归档或清理，不能登记");
        }
    }

    /** 创建文件对象持久化适配器并注入 Mapper。 */
    public ContentFileRepositoryImpl(
            ContentFileMapper mapper, com.contentaiops.platform.infrastructure.mapper.WorkspaceMapper workspaces) {
        this.mapper = mapper;
        this.workspaces = workspaces;
    }

    /** 汇总工作空间内全部文件对象记录的字节总数。 */
    @Override
    public long sumStoredBytes(UUID workspaceId) {
        return mapper.sumStoredBytes(workspaceId);
    }

    /** 按工作空间与文件 ID 查找文件对象。 */
    @Override
    public Optional<ContentFile> findById(UUID workspaceId, UUID fileId) {
        return Optional.ofNullable(mapper.selectOneByWorkspaceAndId(workspaceId, fileId))
                .map(this::toDomain);
    }

    /** 按工作空间与 SHA-256 摘要查找首个存储修订。 */
    @Override
    public Optional<ContentFile> findBySha256(UUID workspaceId, String sha256) {
        return Optional.ofNullable(mapper.selectLatestByWorkspaceAndSha(workspaceId, sha256))
                .map(this::toDomain);
    }

    /** 幂等写入文件对象；并发冲突时回查数据库中的胜出记录。 */
    @Override
    public ContentFile createOrGet(ContentFile file) {
        ContentFileEntity entity = toEntity(file);
        // 依赖唯一键幂等写入，冲突时忽略插入
        mapper.insertIgnoreConflict(entity);
        // 回查唯一键对应的胜出记录，保证并发调用返回同一对象
        ContentFileEntity persisted =
                mapper.selectOneByWorkspaceAndSha(file.workspaceId(), file.sha256(), file.storageRevision());
        if (persisted == null) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.FILE_CREATE_FAILED);
        }
        return toDomain(persisted);
    }

    /** 使用乐观锁更新文件安全状态，并返回版本号递增后的领域对象。 */
    @Override
    public ContentFile updateSecurityStatus(ContentFile file, String engine) {
        workspaces.lockQualification(file.workspaceId());
        int updated = mapper.updateSecurityStatus(
                file.workspaceId(),
                file.id(),
                file.securityStatus().name(),
                file.updatedAt(),
                file.lockVersion(),
                file.securityStatus() == SecurityStatus.SCAN_FAILED ? null : engine);
        // 乐观锁版本不匹配或记录不存在时抛出并发冲突
        if (updated != 1) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.FILE_UPDATE_CONFLICT);
        }
        if (engine != null && mapper.recordScan(file.workspaceId(), file.id(), file.lockVersion() + 1, engine) != 1)
            throw new ApplicationExceptions.Conflict(ErrorMessages.FILE_UPDATE_CONFLICT);
        return ContentFile.reconstitute(
                file.id(),
                file.workspaceId(),
                file.originalName(),
                file.sizeBytes(),
                file.mimeType(),
                file.sha256(),
                file.objectKey(),
                file.uploadStatus(),
                file.securityStatus(),
                file.contentProcessingStatus(),
                file.storageRevision(),
                file.createdAt(),
                file.updatedAt(),
                file.lockVersion() + 1,
                file.lifecycleStatus());
    }

    /** 将领域文件对象转换为持久化实体。 */
    private ContentFileEntity toEntity(ContentFile file) {
        ContentFileEntity entity = new ContentFileEntity();
        entity.setLifecycleStatus(file.lifecycleStatus().name());
        entity.setId(file.id());
        entity.setWorkspaceId(file.workspaceId());
        entity.setOriginalName(file.originalName());
        entity.setSizeBytes(file.sizeBytes());
        entity.setMimeType(file.mimeType());
        entity.setSha256(file.sha256());
        entity.setObjectKey(file.objectKey());
        entity.setUploadStatus(file.uploadStatus().name());
        entity.setSecurityStatus(file.securityStatus().name());
        entity.setContentProcessingStatus(file.contentProcessingStatus().name());
        entity.setStorageRevision(file.storageRevision());
        entity.setCreatedAt(file.createdAt());
        entity.setUpdatedAt(file.updatedAt());
        entity.setLockVersion(file.lockVersion());
        return entity;
    }

    /** 将持久化实体还原为领域文件对象。 */
    private ContentFile toDomain(ContentFileEntity entity) {
        return ContentFile.reconstitute(
                entity.getId(),
                entity.getWorkspaceId(),
                entity.getOriginalName(),
                entity.getSizeBytes(),
                entity.getMimeType(),
                entity.getSha256(),
                entity.getObjectKey(),
                UploadStatus.valueOf(entity.getUploadStatus()),
                SecurityStatus.valueOf(entity.getSecurityStatus()),
                ContentProcessingStatus.valueOf(entity.getContentProcessingStatus()),
                entity.getStorageRevision(),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                entity.getLockVersion(),
                FileLifecycleStatus.valueOf(entity.getLifecycleStatus()));
    }
}
