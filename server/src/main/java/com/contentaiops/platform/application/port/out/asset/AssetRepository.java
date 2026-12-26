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
    /** 新增资产并返回持久化后的领域对象。 */
    Asset create(Asset asset);

    /** 按预期版本号更新资产；版本冲突时抛出业务异常。 */
    Asset update(Asset asset);

    /** 按工作空间和分页窗口查询资产。 */
    List<Asset> findByWorkspace(UUID workspaceId, long offset, int limit);

    /** 按工作空间与资产 ID 联合查询，防止跨租户读取。 */
    Optional<Asset> findById(UUID workspaceId, UUID id);

    void recordCreator(UUID workspaceId, UUID assetId, UUID actorId);

    boolean isVisibleTo(UUID workspaceId, UUID assetId, UUID actorId);

    boolean isOwnedBy(UUID workspaceId, UUID assetId, UUID actorId);

    List<Asset> findVisible(UUID workspaceId, UUID actorId, long offset, int limit);
}
