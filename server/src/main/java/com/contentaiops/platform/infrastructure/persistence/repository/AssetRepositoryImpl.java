package com.contentaiops.platform.infrastructure.persistence.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.domain.asset.Asset;
import com.contentaiops.platform.domain.asset.AssetStatus;
import com.contentaiops.platform.infrastructure.mapper.AssetMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.AssetEntity;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

/** 资产持久化适配器。 */
@Repository
public class AssetRepositoryImpl implements AssetRepository {
    private final AssetMapper mapper;

    public AssetRepositoryImpl(AssetMapper mapper) {
        this.mapper = mapper;
    }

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
        if (mapper.insert(entity) != 1) {
            throw new ApplicationExceptions.Conflict("Asset could not be created");
        }
        return toDomain(entity);
    }

    @Override
    public Asset update(Asset asset) {
        int updated = mapper.updateWithVersion(
                asset.id(),
                asset.workspaceId(),
                asset.title(),
                asset.status().name(),
                asset.updatedAt(),
                asset.lockVersion());
        if (updated != 1) {
            throw new ApplicationExceptions.Conflict("Asset was modified or removed by another request");
        }
        return Asset.reconstitute(
                asset.id(),
                asset.workspaceId(),
                asset.title(),
                asset.status(),
                asset.createdAt(),
                asset.updatedAt(),
                asset.lockVersion() + 1);
    }

    @Override
    public List<Asset> findByWorkspace(UUID workspaceId, long offset, int limit) {
        return mapper.selectPageByWorkspace(workspaceId, offset, limit).stream()
                .map(this::toDomain)
                .toList();
    }

    @Override
    public Optional<Asset> findById(UUID workspaceId, UUID id) {
        return Optional.ofNullable(mapper.selectOne(new LambdaQueryWrapper<AssetEntity>()
                        .eq(AssetEntity::getWorkspaceId, workspaceId)
                        .eq(AssetEntity::getId, id)))
                .map(this::toDomain);
    }

    private Asset toDomain(AssetEntity entity) {
        return Asset.reconstitute(
                entity.getId(),
                entity.getWorkspaceId(),
                entity.getTitle(),
                AssetStatus.valueOf(entity.getStatus()),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                entity.getLockVersion());
    }
}
