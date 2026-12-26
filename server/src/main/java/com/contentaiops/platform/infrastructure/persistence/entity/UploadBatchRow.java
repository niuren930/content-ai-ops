package com.contentaiops.platform.infrastructure.persistence.entity;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 上传批次持久化行，对应 upload_batch 表。 */
public class UploadBatchRow {
    public UUID id;
    public UUID workspaceId;
    public UUID createdBy;
    public OffsetDateTime createdAt;
}
