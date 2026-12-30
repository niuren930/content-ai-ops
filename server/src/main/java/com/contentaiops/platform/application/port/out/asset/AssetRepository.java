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

    /** 在授权范围内先筛选再分页，restrictedActor 非空时仅查该用户可见的非暂存资产。 */
    List<Asset> search(UUID workspaceId, UUID restrictedActor, AssetListFilter filter, long offset, int limit);

    /** 按工作空间与资产 ID 联合查询，防止跨租户读取。 */
    Optional<Asset> findById(UUID workspaceId, UUID id);

    /** 登记资产创建人，用于受制作范围限制时的归属与可见性判断。 */
    void recordCreator(UUID workspaceId, UUID assetId, UUID actorId);

    /** 将制作单暂存资产的上传范围转给新受派制作人。 */
    void replaceCreator(UUID workspaceId, UUID assetId, UUID actorId);

    /** 清除制作单暂存资产的原制作人上传范围。 */
    void clearCreator(UUID workspaceId, UUID assetId);

    /** 判断资产是否对指定用户可见，涵盖归属人、制作单暂存范围等可见规则。 */
    boolean isVisibleTo(UUID workspaceId, UUID assetId, UUID actorId);

    /** 判断资产是否由指定用户创建或归属该用户制作。 */
    boolean isOwnedBy(UUID workspaceId, UUID assetId, UUID actorId);

    /** 是否为尚未成为正式新资产目标的制作单暂存资产。 */
    boolean isWorkOrderStaging(UUID workspaceId, UUID assetId);

    /** 分页查询对指定用户可见的资产列表。 */
    List<Asset> findVisible(UUID workspaceId, UUID actorId, long offset, int limit);

    /** 查询同摘要文件已关联的未撤回未暂存资产；ownerId 非空时仅返回该用户创建的资产。 */
    List<Asset> findCandidatesByFile(UUID workspaceId, UUID fileObjectId, UUID ownerId);

    /** 查询同名且未撤回未暂存的资产；ownerId 非空时仅返回该用户创建的资产。 */
    List<Asset> findCandidatesByTitle(UUID workspaceId, String title, UUID ownerId);
}
