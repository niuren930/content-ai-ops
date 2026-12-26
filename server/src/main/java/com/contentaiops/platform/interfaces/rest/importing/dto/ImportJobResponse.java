package com.contentaiops.platform.interfaces.rest.importing.dto;

import com.contentaiops.platform.domain.importing.ImportJob;
import com.contentaiops.platform.domain.importing.ImportSummary;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 导入任务摘要响应：包含源文件摘要、表头与映射、状态和确认对账计数。 */
public record ImportJobResponse(
        UUID id,
        UUID batchId,
        String status,
        String originalName,
        long sourceSizeBytes,
        String sourceSha256,
        List<String> headers,
        Map<String, String> mapping,
        int totalRows,
        int createdCount,
        int appendedCount,
        int linkedCount,
        int skippedCount,
        int pendingEvidenceCount,
        int failedCount,
        UUID createdBy,
        OffsetDateTime createdAt,
        UUID confirmedBy,
        OffsetDateTime confirmedAt,
        OffsetDateTime updatedAt,
        long lockVersion) {
    /** 将领域导入任务转换为接口摘要响应。 */
    public static ImportJobResponse from(ImportJob job) {
        ImportSummary summary = job.summary();
        return new ImportJobResponse(
                job.id(),
                job.batchId(),
                job.status().name(),
                job.originalName(),
                job.sourceSizeBytes(),
                job.sourceSha256(),
                job.headers(),
                job.mapping(),
                job.totalRows(),
                summary.created(),
                summary.appended(),
                summary.linked(),
                summary.skipped(),
                summary.pendingEvidence(),
                summary.failed(),
                job.createdBy(),
                job.createdAt(),
                job.confirmedBy(),
                job.confirmedAt(),
                job.updatedAt(),
                job.lockVersion());
    }
}
