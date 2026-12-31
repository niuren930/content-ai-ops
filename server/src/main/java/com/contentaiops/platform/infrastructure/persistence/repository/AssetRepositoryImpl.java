package com.contentaiops.platform.infrastructure.persistence.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.port.out.asset.AssetListFilter;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.domain.asset.Asset;
import com.contentaiops.platform.domain.asset.AssetFolder;
import com.contentaiops.platform.domain.asset.AssetStatus;
import com.contentaiops.platform.domain.asset.TeamFolder;
import com.contentaiops.platform.infrastructure.mapper.AssetMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.AssetEntity;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;

/** 资产持久化适配器。 */
@Repository
public class AssetRepositoryImpl implements AssetRepository {
    private final AssetMapper mapper;

    /** 读取当前空间的共享目录。 */
    @Override
    public List<TeamFolder> teamFolders(UUID ws) {
        return mapper.teamFolders(ws);
    }

    /** 转换唯一键和乐观锁冲突。 */
    @Override
    public void saveTeamFolder(UUID ws, TeamFolder folder) {
        try {
            int count = folder.lockVersion() == 0 ? mapper.createTeam(ws, folder) : mapper.editTeam(ws, folder);
            if (count != 1) throw new ApplicationExceptions.Conflict("目录已更新，请刷新重试");
        } catch (DuplicateKeyException exception) {
            throw new ApplicationExceptions.Conflict("同级已有该名称的团队目录");
        }
    }

    /** 目录删除需确认版本并先处理子目录。 */
    @Override
    public void deleteTeamFolder(UUID ws, UUID id, long version) {
        if (mapper.deleteTeam(ws, id, version) != 1) throw new ApplicationExceptions.Conflict("目录已变更或含子目录，请刷新后先处理子目录");
    }

    /** 锁定本次可能被修改的内容。 */
    @Override
    public List<UUID> lockWritable(UUID ws, UUID author, List<UUID> ids) {
        return mapper.lockWritable(ws, author, ids);
    }
    /** 取得原有目录。 */
    @Override
    public List<UUID> placements(UUID ws, List<UUID> ids) {
        return mapper.placements(ws, ids);
    }
    /** 移入或解除团队归类。 */
    @Override
    public void place(UUID ws, UUID folder, List<UUID> ids) {
        if (folder == null) mapper.unplace(ws, ids);
        else mapper.place(ws, folder, ids);
    }
    /** 按页取标签和收藏。 */
    @Override
    public List<Mark> marks(UUID ws, UUID owner, List<UUID> ids) {
        return mapper.marks(ws, owner, ids);
    }
    /** 收藏与访问分别更新。 */
    @Override
    public void bookmark(UUID ws, UUID owner, UUID asset, Boolean favorite) {
        if (favorite == null) mapper.visit(ws, owner, asset);
        else mapper.favorite(ws, owner, asset, favorite);
    }
    /** 单个标签的批量增删。 */
    @Override
    public void label(UUID ws, List<UUID> ids, String label, boolean remove) {
        if (remove) mapper.removeLabel(ws, ids, label);
        else mapper.addLabel(ws, ids, label);
    }

    /** 仅列出当前账号自己的目录。 */
    @Override
    public List<AssetFolder> folders(UUID ws, UUID owner) {
        return mapper.folders(ws, owner);
    }

    /** 读目录和锁定目标共用空间与账号约束。 */
    @Override
    public Optional<AssetFolder> folder(UUID ws, UUID owner, UUID id, boolean lock) {
        return Optional.ofNullable(mapper.folder(ws, owner, id, lock));
    }

    /** 目录重名和并发编辑均提示用户复核。 */
    @Override
    public void saveFolder(UUID ws, UUID owner, AssetFolder folder, boolean create) {
        try {
            int changed = create ? mapper.createFolder(ws, owner, folder) : mapper.renameFolder(ws, owner, folder);
            if (changed != 1) throw new ApplicationExceptions.Conflict("文件夹已变化，请刷新后重试");
        } catch (DuplicateKeyException e) {
            throw new ApplicationExceptions.Conflict("已有同名文件夹，请更换名称");
        }
    }

    /** 删除期间仍要求版本匹配。 */
    @Override
    public void deleteFolder(UUID ws, UUID owner, UUID id, long version) {
        if (mapper.deleteFolder(ws, owner, id, version) != 1) throw new ApplicationExceptions.Conflict("文件夹已变化，请刷新后重试");
    }

    /** 一次查询确认整个批次仍在可见目录内。 */
    @Override
    public int countVisible(UUID ws, UUID restrictedActor, List<UUID> ids) {
        return mapper.countVisible(ws, restrictedActor, ids);
    }

    /** 入夹与移出均不修改资产记录。 */
    @Override
    public void fileAssets(UUID ws, UUID owner, UUID folder, List<UUID> ids) {
        if (folder == null) mapper.unfileAssets(ws, owner, ids);
        else mapper.fileAssets(ws, owner, folder, ids);
    }

    /** 仅当资产尚未记录创建人时写入创建人标识。 */
    public void recordCreator(UUID workspaceId, UUID assetId, UUID actorId) {
        mapper.recordCreator(workspaceId, assetId, actorId);
    }

    /** 覆盖资产创建人标识，未命中资产时抛出未找到异常。 */
    public void replaceCreator(UUID workspaceId, UUID assetId, UUID actorId) {
        // 影响行数为 0 说明资产不存在或不属于该工作空间
        if (mapper.replaceCreator(workspaceId, assetId, actorId) != 1) {
            throw new ApplicationExceptions.NotFound(ErrorMessages.ASSET_NOT_FOUND);
        }
    }

    /** 清空资产创建人标识，未命中资产时抛出未找到异常。 */
    public void clearCreator(UUID workspaceId, UUID assetId) {
        // 影响行数为 0 说明资产不存在或不属于该工作空间
        if (mapper.clearCreator(workspaceId, assetId) != 1) {
            throw new ApplicationExceptions.NotFound(ErrorMessages.ASSET_NOT_FOUND);
        }
    }

    /** 判断资产是否对操作人可见（创建人、文件创建人或版本创建/审核人）。 */
    public boolean isVisibleTo(UUID workspaceId, UUID assetId, UUID actorId) {
        return mapper.visible(workspaceId, assetId, actorId);
    }

    /** 判断操作人是否为资产创建人。 */
    public boolean isOwnedBy(UUID workspaceId, UUID assetId, UUID actorId) {
        return mapper.owned(workspaceId, assetId, actorId);
    }

    /** 判断资产是否为未发布完成制作单的暂存资产。 */
    public boolean isWorkOrderStaging(UUID workspaceId, UUID assetId) {
        return mapper.staging(workspaceId, assetId);
    }

    /** 分页查询操作人可见且非暂存的资产，并还原为领域对象。 */
    public List<Asset> findVisible(UUID workspaceId, UUID actorId, long offset, int limit) {
        return search(workspaceId, actorId, new AssetListFilter(null, null, null), offset, limit);
    }

    /** 空间、受限主体和业务条件共同参与查询，避免先分页再过滤导致漏项。 */
    @Override
    public List<Asset> search(UUID workspaceId, UUID restrictedActor, AssetListFilter filter, long offset, int limit) {
        String publication =
                filter.publication() == null ? null : filter.publication().name();
        return mapper
                .search(
                        workspaceId,
                        restrictedActor == null && filter.library() != null
                                ? filter.personal().ownerId()
                                : restrictedActor,
                        filter.title(),
                        publication,
                        filter.sort().name(),
                        filter.personal(),
                        filter.library(),
                        restrictedActor == null,
                        offset,
                        limit)
                .stream()
                .map(this::toDomain)
                .toList();
    }

    /** 查询同摘要文件已关联的可写候选资产。 */
    @Override
    public List<Asset> findCandidatesByFile(UUID workspaceId, UUID fileObjectId, UUID ownerId) {
        return mapper.findCandidatesByFile(workspaceId, fileObjectId, ownerId).stream()
                .map(this::toDomain)
                .toList();
    }

    /** 查询同名的可写候选资产。 */
    @Override
    public List<Asset> findCandidatesByTitle(UUID workspaceId, String title, UUID ownerId) {
        return mapper.findCandidatesByTitle(workspaceId, title, ownerId).stream()
                .map(this::toDomain)
                .toList();
    }

    /** 创建资产持久化适配器并注入 MyBatis-Plus Mapper。 */
    public AssetRepositoryImpl(AssetMapper mapper) {
        this.mapper = mapper;
    }

    /** 将新资产写入数据库，并返回持久化后的领域对象。 */
    @Override
    public Asset create(Asset asset) {
        AssetEntity entity = new AssetEntity();
        entity.setId(asset.id());
        entity.setWorkspaceId(asset.workspaceId());
        entity.setCreatedAt(asset.createdAt());
        entity.setLockVersion(0L);
        entity.setTitle(asset.title());
        entity.setStatus(asset.status().name());
        entity.setUpdatedAt(asset.updatedAt());
        // 插入失败时抛出资产创建冲突
        if (mapper.insert(entity) != 1) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.ASSET_CREATE_FAILED);
        }
        return toDomain(entity);
    }

    /** 使用租户范围和乐观锁版本号更新资产，更新失败时抛出冲突异常。 */
    @Override
    public Asset update(Asset asset) {
        // 按租户范围与乐观锁版本号执行更新
        int updated = mapper.updateWithVersion(
                asset.id(),
                asset.workspaceId(),
                asset.title(),
                asset.status().name(),
                asset.updatedAt(),
                asset.lockVersion());
        // 版本不匹配或记录不存在时视为并发冲突
        if (updated != 1) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.ASSET_UPDATE_CONFLICT);
        }
        // 返回版本号递增后的领域资产
        return Asset.reconstitute(
                asset.id(),
                asset.workspaceId(),
                asset.title(),
                asset.status(),
                asset.createdAt(),
                asset.updatedAt(),
                asset.lockVersion() + 1,
                asset.currentVersionId());
    }

    /** 按工作空间和分页窗口查询资产。 */
    @Override
    public List<Asset> findByWorkspace(UUID workspaceId, long offset, int limit) {
        return search(workspaceId, null, new AssetListFilter(null, null, null), offset, limit);
    }

    /** 按工作空间与资产 ID 联合定位资产，避免跨租户读取。 */
    @Override
    public Optional<Asset> findById(UUID workspaceId, UUID id) {
        return Optional.ofNullable(mapper.selectOne(new LambdaQueryWrapper<AssetEntity>()
                        .eq(AssetEntity::getWorkspaceId, workspaceId)
                        .eq(AssetEntity::getId, id)))
                .map(this::toDomain);
    }

    /** 将持久化实体转换为领域资产对象。 */
    private Asset toDomain(AssetEntity entity) {
        return Asset.reconstitute(
                entity.getId(),
                entity.getWorkspaceId(),
                entity.getTitle(),
                AssetStatus.valueOf(entity.getStatus()),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                entity.getLockVersion(),
                entity.getCurrentVersionId());
    }
}
