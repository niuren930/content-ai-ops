package com.contentaiops.platform.domain.processing;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

/** 文件异步处理任务。 */
public record ProcessingTask(
        UUID id,
        UUID workspaceId,
        UUID fileObjectId,
        ProcessingTaskType taskType,
        ProcessingTaskStatus status,
        int attempts,
        int maxAttempts,
        OffsetDateTime availableAt,
        OffsetDateTime startedAt,
        OffsetDateTime finishedAt,
        String lastError,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
    /** 校验任务字段与尝试次数边界。 */
    public ProcessingTask {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(fileObjectId, "fileObjectId");
        Objects.requireNonNull(taskType, "taskType");
        Objects.requireNonNull(status, "status");
        if (maxAttempts < 1 || attempts < 0 || attempts > maxAttempts) {
            throw new IllegalArgumentException("处理任务尝试次数无效");
        }
        Objects.requireNonNull(availableAt, "availableAt");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
    }

    /** 创建待执行的安全扫描任务。 */
    public static ProcessingTask securityScan(
            UUID workspaceId, UUID fileObjectId, OffsetDateTime now, int maxAttempts) {
        return new ProcessingTask(
                UUID.randomUUID(),
                workspaceId,
                fileObjectId,
                ProcessingTaskType.SECURITY_SCAN,
                ProcessingTaskStatus.PENDING,
                0,
                maxAttempts,
                now,
                null,
                null,
                null,
                now,
                now);
    }

    /** 从持久化数据还原任务。 */
    public static ProcessingTask reconstitute(
            UUID id,
            UUID workspaceId,
            UUID fileObjectId,
            ProcessingTaskType taskType,
            ProcessingTaskStatus status,
            int attempts,
            int maxAttempts,
            OffsetDateTime availableAt,
            OffsetDateTime startedAt,
            OffsetDateTime finishedAt,
            String lastError,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {
        return new ProcessingTask(
                id,
                workspaceId,
                fileObjectId,
                taskType,
                status,
                attempts,
                maxAttempts,
                availableAt,
                startedAt,
                finishedAt,
                lastError,
                createdAt,
                updatedAt);
    }

    /** 判断当前尝试失败后是否仍可重试。 */
    public boolean canRetry() {
        return attempts < maxAttempts;
    }
}
