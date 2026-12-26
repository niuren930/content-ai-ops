package com.contentaiops.platform.application.port.out.asset;

import com.contentaiops.platform.domain.asset.AssetVersion;
import com.contentaiops.platform.domain.asset.VersionDecision;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 资产版本、当前版本指针与处理决定记录的持久化端口。 */
public interface AssetVersionRepository {
    /** 锁定资产行，串行化同一资产的版本创建与状态流转。 */
    void lockAsset(UUID workspaceId, UUID assetId);

    /** 获取资产下一个版本序号，保证同一资产版本号递增。 */
    int nextNumber(UUID workspaceId, UUID assetId);

    /** 按工作空间、资产与版本 ID 查询版本，防止跨租户或跨资产读取。 */
    Optional<AssetVersion> find(UUID workspaceId, UUID assetId, UUID versionId);

    /** 按工作空间和版本 ID 查询，供领取与发布清单在只知道版本 ID 时使用。 */
    Optional<AssetVersion> findByWorkspaceAndId(UUID workspaceId, UUID versionId);

    /** 按幂等键查询同一操作人在该资产下已创建的版本。 */
    Optional<AssetVersion> findRequest(UUID workspaceId, UUID assetId, UUID actorId, UUID requestKey);

    /** 分页查询资产版本；restrictedActorId 非空时仅返回该用户制作或被指派审核的版本。 */
    List<AssetVersion> list(UUID workspaceId, UUID assetId, UUID restrictedActorId, long offset, int limit);

    /** 新增版本并返回持久化结果。 */
    AssetVersion create(AssetVersion version);

    /** 按乐观锁版本号更新版本；并发冲突时抛出业务异常。 */
    AssetVersion update(AssetVersion version);

    /** 追加审核、许可核验或撤回等版本处理决定记录。 */
    void appendDecision(VersionDecision decision);

    /** 分页查询指定版本的处理决定记录，按时间顺序返回。 */
    List<VersionDecision> decisions(UUID workspaceId, UUID versionId, long offset, int limit);

    /** 将指定版本设为资产当前版本。 */
    void setCurrent(UUID workspaceId, UUID assetId, UUID versionId);

    /** 仅当资产当前版本等于指定版本时清除当前版本标记。 */
    void clearCurrent(UUID workspaceId, UUID assetId, UUID versionId);
}
