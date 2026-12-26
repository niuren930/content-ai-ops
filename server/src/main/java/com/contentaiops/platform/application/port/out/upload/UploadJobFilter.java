package com.contentaiops.platform.application.port.out.upload;

import com.contentaiops.platform.domain.upload.UploadJobStatus;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * 上传任务队列筛选条件。
 *
 * <p>createdBy 为上传人范围；status、batchId、extension、failureCode 及时间范围均可为空表示不过滤。
 */
public record UploadJobFilter(
        UUID createdBy,
        UploadJobStatus status,
        UUID batchId,
        String extension,
        String failureCode,
        OffsetDateTime createdFrom,
        OffsetDateTime createdTo) {}
