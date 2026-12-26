package com.contentaiops.platform.domain.upload;

import java.util.Objects;
import java.util.UUID;

/** 重复候选文件已关联的资产摘要，供预检结果提示用户选择关联或追加版本。 */
public record DuplicateAsset(UUID assetId, String title, String status) {
    /** 校验资产摘要字段。 */
    public DuplicateAsset {
        Objects.requireNonNull(assetId, "assetId");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(status, "status");
    }
}
