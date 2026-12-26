package com.contentaiops.platform.domain.asset;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 版本审核或状态决策记录：保存操作人、决策结论、原因、时间和逐项检查结果。 */
public record VersionDecision(
        UUID id,
        UUID workspaceId,
        UUID versionId,
        UUID actorId,
        String decision,
        String reason,
        OffsetDateTime createdAt,
        java.util.Map<String, Boolean> checks) {
    /** 将审核检查项复制为不可变映射，避免外部修改已记录的决策检查结果。 */
    public VersionDecision {
        // 防御性复制检查项，保证决策记录不可变
        checks = java.util.Map.copyOf(checks);
    }
}
