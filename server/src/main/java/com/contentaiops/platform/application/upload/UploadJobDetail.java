package com.contentaiops.platform.application.upload;

import com.contentaiops.platform.domain.upload.DuplicateAsset;
import com.contentaiops.platform.domain.upload.UploadJob;
import java.util.List;

/** 上传任务详情：任务本体、关联文件的安全状态及重复候选资产列表。 */
public record UploadJobDetail(
        UploadJob job,
        String fileSecurityStatus,
        List<DuplicateAsset> duplicateAssets,
        /** 仅本人可续传时返回，单位字节。 */
        Long receivedPartBytes,
        /** 可续传文件的原始声明字节数。 */
        Long declaredSizeBytes) {
    /** 普通任务沿用原响应，不暴露分片信息。 */
    public UploadJobDetail(UploadJob job, String fileSecurityStatus, List<DuplicateAsset> duplicateAssets) {
        this(job, fileSecurityStatus, duplicateAssets, null, null);
    }
    /** 复制重复候选列表，避免调用方修改后影响详情。 */
    public UploadJobDetail {
        duplicateAssets = List.copyOf(duplicateAssets == null ? List.of() : duplicateAssets);
    }
}
