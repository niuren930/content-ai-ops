package com.contentaiops.platform.infrastructure.persistence.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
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
    public Asset save(Asset asset) {
        AssetEntity entity = mapper.selectById(asset.id());
        boolean isNew = entity == null;
        if (isNew) {
            entity = new AssetEntity();
            entity.setId(asset.id());
            entity.setWorkspaceId(asset.workspaceId());
            entity.setCreatedAt(asset.createdAt());
            entity.setLockVersion(0L);
        }
        entity.setTitle(asset.title());
        entity.setStatus(asset.status().name());
        entity.setUpdatedAt(asset.updatedAt());
        if (isNew) {
            mapper.insert(entity);
        } else {
            mapper.updateById(entity);
        }
        return toDomain(entity);
    }

    @Override
    public List<Asset> findByWorkspace(UUID workspaceId) {
        return mapper
                .selectList(new LambdaQueryWrapper<AssetEntity>()
                        .eq(AssetEntity::getWorkspaceId, workspaceId)
                        .orderByDesc(AssetEntity::getCreatedAt))
                .stream()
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
                entity.getUpdatedAt());
    }
}
