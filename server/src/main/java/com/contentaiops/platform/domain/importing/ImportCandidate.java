package com.contentaiops.platform.domain.importing;

import java.util.Objects;
import java.util.UUID;

/** 导入预览中的重复候选资产摘要。 */
public record ImportCandidate(UUID assetId, String title, String status, ImportCandidateReason reason) {
    /** 校验候选项字段完整。 */
    public ImportCandidate {
        Objects.requireNonNull(assetId, "assetId");
        title = title == null ? "" : title;
        status = status == null ? "" : status;
        Objects.requireNonNull(reason, "reason");
    }
}
