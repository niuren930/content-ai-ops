package com.contentaiops.platform.application.port.out.asset;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.contentaiops.platform.domain.asset.Asset;

/** 内容资产持久化端口。 */
public interface AssetRepository {
    Asset create(UUID workspaceId, String title, UUID actorId);

    List<Asset> findByWorkspace(UUID workspaceId);

    Optional<Asset> findById(UUID workspaceId, UUID id);
}
