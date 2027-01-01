package com.contentaiops.platform.infrastructure.persistence.repository;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.port.out.file.AssetFileRepository;
import com.contentaiops.platform.domain.file.AssetFile;
import com.contentaiops.platform.domain.file.ContentFile;
import com.contentaiops.platform.domain.file.ContentProcessingStatus;
import com.contentaiops.platform.domain.file.FileLifecycleStatus;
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
    /** 搜索和进度与后台索引共用本地识别开关。 */
    private final boolean ocr;

    /** 将 PostgreSQL 通配符和转义符视为普通字符，禁止用户扩张匹配范围。 */
    @Override
    public List<TextHit> searchText(
            UUID ws,
            UUID actor,
            boolean restrictedAssets,
            boolean restrictedFiles,
            String query,
            boolean currentOnly,
            long offset,
            int limit) {
        String pattern = "%" + query.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        return mapper
                .searchText(
                        ws, actor, restrictedAssets, restrictedFiles, query, pattern, currentOnly, offset, limit, ocr)
                .stream()
                .map(row -> new TextHit(
                        toDomain(row),
                        row.assetTitle,
                        row.beforeText,
                        row.matched,
                        row.afterText,
                        row.partial,
                        row.currentVersion,
                        row.ocrPage,
                        row.ocrConfidence))
                .toList();
    }
    /** 只对后台支持的格式统计覆盖情况。 */
    @Override
    public TextCoverage textCoverage(
            UUID ws, UUID actor, boolean restrictedAssets, boolean restrictedFiles, boolean currentOnly) {
        return mapper.textCoverage(
                ws,
                actor,
                restrictedAssets,
                restrictedFiles,
                com.contentaiops.platform.domain.file.DocumentText.formats(ocr),
                currentOnly,
                ocr);
    }

    /** 将已按资产和附件分别校验的当前候选还原为领域对象。 */
    @Override
    public List<AssetFile> previews(
            UUID workspaceId,
            List<UUID> ids,
            UUID fileId,
            UUID actorId,
            boolean restrictedAssets,
            boolean restrictedFiles) {
        return mapper.previews(workspaceId, ids, fileId, actorId, restrictedAssets, restrictedFiles).stream()
                .map(this::toDomain)
                .toList();
    }

    /** 判断操作人是否可通过未撤回资产或其有效版本访问指定文件对象。 */
    public boolean hasAccessibleAsset(UUID workspaceId, UUID fileId, UUID actorId) {
        return mapper.hasAccessibleAsset(workspaceId, fileId, actorId);
    }

    /** 判断资产是否为未发布完成制作单的暂存资产。 */
    public boolean isWorkOrderStagingAsset(UUID workspaceId, UUID assetId) {
        return mapper.isWorkOrderStagingAsset(workspaceId, assetId);
    }

    /** 按工作空间与资产分页查询操作人可见的关联文件，并还原为领域对象。 */
    public List<AssetFile> findVisibleByAsset(UUID workspaceId, UUID assetId, UUID actorId, long offset, int limit) {
        return mapper.visibleByAsset(workspaceId, assetId, actorId, offset, limit).stream()
                .map(this::toDomain)
                .toList();
    }

    /** 创建资产文件持久化适配器并注入 Mapper。 */
    public AssetFileRepositoryImpl(
            AssetFileMapper mapper, com.contentaiops.platform.application.file.TextIndexPolicy policy) {
        this.ocr = policy.ocr();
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
        // 依赖唯一键幂等写入，重复关联时忽略冲突
        mapper.insertIgnoreConflict(entity);
        // 回查唯一键对应的胜出关联记录，保证并发调用返回同一结果
        AssetFileRow row = mapper.selectOne(attachment.workspaceId(), attachment.assetId(), attachment.fileId());
        // 插入与回查均未命中说明关联失败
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

    /** 判断文件对象是否关联到未撤回资产或具有有效版本的资产。 */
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
                row.getFileCreatedAt(),
                row.getFileUpdatedAt(),
                row.getFileLockVersion(),
                FileLifecycleStatus.valueOf(row.getLifecycleStatus()));
        return new AssetFile(
                row.getAttachmentId(),
                row.getWorkspaceId(),
                row.getAssetId(),
                file,
                UUID.fromString(row.getAttachmentCreatedBy()),
                row.getAttachmentCreatedAt());
    }
}
