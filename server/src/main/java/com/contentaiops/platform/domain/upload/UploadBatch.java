package com.contentaiops.platform.domain.upload;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

/** 上传批次：一次连续上传动作的分组标识。 */
public record UploadBatch(UUID id, UUID workspaceId, UUID createdBy, OffsetDateTime createdAt) {
    /** 校验批次字段完整且属于同一工作空间。 */
    public UploadBatch {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(createdBy, "createdBy");
        Objects.requireNonNull(createdAt, "createdAt");
    }

    /** 创建新的上传批次。 */
    public static UploadBatch create(UUID workspaceId, UUID createdBy, OffsetDateTime now) {
        return new UploadBatch(UUID.randomUUID(), workspaceId, createdBy, Objects.requireNonNull(now, "now"));
    }
}
