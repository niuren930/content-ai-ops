package com.contentaiops.platform.infrastructure.persistence.entity;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 上传任务持久化行，对应 upload_job 表。 */
public class UploadJobRow {
    public UUID id;
    public UUID workspaceId;
    public UUID batchId;
    public String status;
    public String originalName;
    public long sizeBytes;
    public String declaredMimeType;
    public String detectedMimeType;
    public String mimeType;
    public String sha256;
    public UUID fileObjectId;
    public UUID duplicateFileId;
    public String failureCode;
    public String failureReason;
    public String confirmAction;
    public UUID resultAssetId;
    public UUID resultVersionId;
    public UUID createdBy;
    public OffsetDateTime createdAt;
    public OffsetDateTime updatedAt;
    public long lockVersion;
    public UUID retryOfJobId;
}
