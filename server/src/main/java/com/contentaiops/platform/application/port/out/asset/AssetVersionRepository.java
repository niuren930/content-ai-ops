package com.contentaiops.platform.application.port.out.asset;

import com.contentaiops.platform.domain.asset.AssetVersion;
import com.contentaiops.platform.domain.asset.VersionDecision;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AssetVersionRepository {
    void lockAsset(UUID workspaceId, UUID assetId);

    int nextNumber(UUID workspaceId, UUID assetId);

    Optional<AssetVersion> find(UUID workspaceId, UUID assetId, UUID versionId);

    /** 按工作空间和版本 ID 查询，供领取与发布清单在只知道版本 ID 时使用。 */
    Optional<AssetVersion> findByWorkspaceAndId(UUID workspaceId, UUID versionId);

    Optional<AssetVersion> findRequest(UUID workspaceId, UUID assetId, UUID actorId, UUID requestKey);

    List<AssetVersion> list(UUID workspaceId, UUID assetId, UUID restrictedActorId, long offset, int limit);

    AssetVersion create(AssetVersion version);

    AssetVersion update(AssetVersion version);

    void appendDecision(VersionDecision decision);

    List<VersionDecision> decisions(UUID workspaceId, UUID versionId, long offset, int limit);

    void setCurrent(UUID workspaceId, UUID assetId, UUID versionId);

    void clearCurrent(UUID workspaceId, UUID assetId, UUID versionId);
}
