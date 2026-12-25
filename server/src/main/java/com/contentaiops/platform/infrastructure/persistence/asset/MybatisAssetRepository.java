package com.contentaiops.platform.infrastructure.persistence.asset;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.domain.asset.Asset;
import com.contentaiops.platform.domain.asset.AssetStatus;
import com.contentaiops.platform.infrastructure.persistence.entity.AssetEntity;
import com.contentaiops.platform.infrastructure.persistence.mapper.AssetMapper;

/** MyBatis-Plus 资产持久化适配器。 */
@Repository
public class MybatisAssetRepository implements AssetRepository {
    private final AssetMapper mapper;

    public MybatisAssetRepository(AssetMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public Asset create(UUID workspaceId, String title, UUID actorId) {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        AssetEntity entity = new AssetEntity();
        entity.setId(UUID.randomUUID());
        entity.setWorkspaceId(workspaceId);
        entity.setTitle(title);
        entity.setStatus(AssetStatus.DRAFT.name());
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        entity.setCreatedBy(actorId.toString());
        entity.setUpdatedBy(actorId.toString());
        entity.setLockVersion(0L);
        mapper.insert(entity);
        return toDomain(entity);
    }

    @Override
    public List<Asset> findByWorkspace(UUID workspaceId) {
        return mapper.selectList(new LambdaQueryWrapper<AssetEntity>()
                .eq(AssetEntity::getWorkspaceId, workspaceId)
                .orderByDesc(AssetEntity::getCreatedAt)).stream().map(this::toDomain).toList();
    }

    @Override
    public Optional<Asset> findById(UUID workspaceId, UUID id) {
        return mapper.selectList(new LambdaQueryWrapper<AssetEntity>()
                .eq(AssetEntity::getWorkspaceId, workspaceId)
                .eq(AssetEntity::getId, id)).stream().findFirst().map(this::toDomain);
    }

    private Asset toDomain(AssetEntity entity) {
        return new Asset(entity.getId(), entity.getWorkspaceId(), entity.getTitle(),
                AssetStatus.valueOf(entity.getStatus()), entity.getCreatedAt());
    }
}
