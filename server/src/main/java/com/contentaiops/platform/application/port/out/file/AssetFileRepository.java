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
    /** 幂等建立资产与文件的关联。 */
    AssetFile createOrGet(AssetFile attachment);

    /** 按工作空间、资产与文件联合查询关联。 */
    Optional<AssetFile> find(UUID workspaceId, UUID assetId, UUID fileId);

    /** 按工作空间与资产分页查询关联文件。 */
    List<AssetFile> findByAsset(UUID workspaceId, UUID assetId, long offset, int limit);
}
