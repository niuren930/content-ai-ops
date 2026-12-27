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
        OffsetDateTime updatedAt,
        /** 发起此事件或当前任务流程的请求标识，历史缺失按对象身份回退。 */
        String requestId,
        /** 原调用链标识，普通重试和租约回收保持。 */
        String traceId) {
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
        requestId = requestId == null || requestId.isBlank() ? "task-" + id : requestId;
        traceId = traceId == null || traceId.isBlank() ? requestId : traceId;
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
                now,
                null,
                null);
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
                updatedAt,
                null,
                null);
    }

    /** 判断当前尝试失败后是否仍可重试。 */
    public boolean canRetry() {
        return attempts < maxAttempts;
    }
    /** 显式传递原请求追踪标识，历史缺失值以本对象身份回退，不伪造原 HTTP 关联。 */
    public ProcessingTask withTrace(String requestId, String traceId) {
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
                updatedAt,
                requestId,
                traceId);
    }
}
