package com.contentaiops.platform.application.port.out.file;

import com.contentaiops.platform.domain.file.AssetFile;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 资产文件关联持久化端口。
 *
 * <p>查询始终同时限定 workspaceId 与 assetId，避免通过文件或资产 ID 跨租户访问。
 */
public interface AssetFileRepository {
    /** 按授权范围读取每份资产的封面候选，提供文件标识时只检查该文件。 */
    List<AssetFile> previews(
            UUID workspaceId,
            List<UUID> ids,
            UUID fileId,
            UUID actorId,
            boolean restrictedAssets,
            boolean restrictedFiles);

    /** 幂等建立资产与文件的关联。 */
    AssetFile createOrGet(AssetFile attachment);

    /** 按工作空间、资产与文件联合查询关联。 */
    Optional<AssetFile> find(UUID workspaceId, UUID assetId, UUID fileId);

    /** 按工作空间与资产分页查询关联文件。 */
    List<AssetFile> findByAsset(UUID workspaceId, UUID assetId, long offset, int limit);

    /** 仅共享底层文件不扩大取用资格；至少要有未撤回资产关联。 */
    boolean hasActiveAsset(UUID workspaceId, UUID fileId);

    /** 判断文件是否关联到指定用户可访问的未撤回资产。 */
    boolean hasAccessibleAsset(UUID workspaceId, UUID fileId, UUID actorId);

    /** 是否为仍处于制作暂存阶段、不能由普通资产入口读取文件的资产。 */
    boolean isWorkOrderStagingAsset(UUID workspaceId, UUID assetId);

    /** 分页查询资产文件关联，仅返回指定用户可见范围内的文件。 */
    List<AssetFile> findVisibleByAsset(UUID workspaceId, UUID assetId, UUID actorId, long offset, int limit);
}
