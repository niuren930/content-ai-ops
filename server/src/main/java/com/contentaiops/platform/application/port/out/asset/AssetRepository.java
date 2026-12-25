package com.contentaiops.platform.application.port.out.asset;

import com.contentaiops.platform.domain.asset.Asset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 内容资产持久化端口。
 *
 * <p>多租户约束：所有按 ID 的查询必须同时携带 workspaceId，禁止仅凭资源 ID 定位。
 */
public interface AssetRepository {
    Asset save(Asset asset);

    List<Asset> findByWorkspace(UUID workspaceId);

    Optional<Asset> findById(UUID workspaceId, UUID id);
}
