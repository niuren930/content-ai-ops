package com.contentaiops.platform.interfaces.rest.importing.dto;

import com.contentaiops.platform.application.importing.ImportJobDetail;
import com.contentaiops.platform.domain.importing.ImportJob;
import com.contentaiops.platform.domain.importing.ImportSummary;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 导入任务详情响应：任务摘要与按原始行号排序的逐行预览/结果。 */
public record ImportJobDetailResponse(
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
        long lockVersion,
        List<ImportRowResponse> rows) {
    /** 将应用层详情转换为接口响应。 */
    public static ImportJobDetailResponse from(ImportJobDetail detail) {
        ImportJob job = detail.job();
        ImportSummary summary = job.summary();
        return new ImportJobDetailResponse(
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
                job.lockVersion(),
                detail.rows().stream().map(ImportRowResponse::from).toList());
    }
}
