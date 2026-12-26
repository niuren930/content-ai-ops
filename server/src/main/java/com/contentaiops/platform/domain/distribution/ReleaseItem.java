package com.contentaiops.platform.domain.distribution;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.UUID;

/** 发布清单修订中锁定的具体资产版本。 */
public record ReleaseItem(
        UUID id,
        UUID workspaceId,
        UUID releaseRevisionId,
        UUID assetId,
        UUID assetVersionId,
        String title,
        String typeCode,
        OffsetDateTime createdAt) {

    /** 校验清单项标识、标题与资料类型编码，并将创建时间统一为 UTC。 */
    public ReleaseItem {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(releaseRevisionId, "releaseRevisionId");
        Objects.requireNonNull(assetId, "assetId");
        Objects.requireNonNull(assetVersionId, "assetVersionId");
        title = title == null ? "" : title.trim();
        // 标题去除空白后不能为空且不超过 512 个字符
        if (title.isEmpty() || title.length() > 512) {
            throw new IllegalArgumentException("清单内容标题不能为空且不能超过 512 个字符");
        }
        // 资料类型编码限定为 1 至 64 位字母、数字或 ._-
        if (typeCode == null || !typeCode.matches("[a-zA-Z0-9._-]{1,64}")) {
            throw new IllegalArgumentException("资料类型必须是 1 至 64 位字母、数字或 ._- 编码");
        }
        if (createdAt == null) throw new IllegalArgumentException("创建时间不能为空");
        createdAt = createdAt.withOffsetSameInstant(ZoneOffset.UTC);
    }
}
