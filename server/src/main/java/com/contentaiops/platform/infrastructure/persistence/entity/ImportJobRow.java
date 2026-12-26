package com.contentaiops.platform.infrastructure.persistence.entity;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 导入任务持久化行，对应 import_job 表；JSONB 列以字符串文本读写。 */
public class ImportJobRow {
    public UUID id;
    public UUID workspaceId;
    public UUID batchId;
    public String status;
    public String originalName;
    public long sourceSizeBytes;
    public String sourceSha256;
    public String headersJson;
    public String mappingJson;
    public int totalRows;
    public int createdCount;
    public int appendedCount;
    public int linkedCount;
    public int skippedCount;
    public int pendingEvidenceCount;
    public int failedCount;
    public UUID createdBy;
    public OffsetDateTime createdAt;
    public UUID confirmedBy;
    public OffsetDateTime confirmedAt;
    public OffsetDateTime updatedAt;
    public long lockVersion;
}
