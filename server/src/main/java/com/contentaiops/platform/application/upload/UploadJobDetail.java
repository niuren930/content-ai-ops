package com.contentaiops.platform.application.upload;

import com.contentaiops.platform.domain.upload.DuplicateAsset;
import com.contentaiops.platform.domain.upload.UploadJob;
import java.util.List;

/** 上传任务详情：任务本体、关联文件的安全状态及重复候选资产列表。 */
public record UploadJobDetail(UploadJob job, String fileSecurityStatus, List<DuplicateAsset> duplicateAssets) {
    /** 复制重复候选列表，避免调用方修改后影响详情。 */
    public UploadJobDetail {
        duplicateAssets = List.copyOf(duplicateAssets == null ? List.of() : duplicateAssets);
    }
}
