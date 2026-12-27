package com.contentaiops.platform.domain.processing;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

/** 业务事务内写入、异步中继的领域事件。 */
public record OutboxEvent(
        UUID id,
        UUID workspaceId,
        String aggregateType,
        UUID aggregateId,
        String eventType,
        String payload,
        OutboxStatus status,
        int attempts,
        OffsetDateTime availableAt,
        OffsetDateTime createdAt,
        /** 发起此事件或当前任务流程的请求标识，历史缺失按对象身份回退。 */
        String requestId,
        /** 原调用链标识，普通重试和租约回收保持。 */
        String traceId) {
    /** 校验事件必备字段。 */
    public OutboxEvent {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(payload, "payload");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(availableAt, "availableAt");
        Objects.requireNonNull(createdAt, "createdAt");
        requestId = requestId == null || requestId.isBlank() ? "event-" + id : requestId;
        traceId = traceId == null || traceId.isBlank() ? requestId : traceId;
    }

    /** 创建文件上传完成事件。 */
    public static OutboxEvent fileUploaded(UUID workspaceId, UUID fileId, OffsetDateTime now) {
        return new OutboxEvent(
                UUID.randomUUID(),
                workspaceId,
                "FileObject",
                fileId,
                "FILE_UPLOADED",
                "{}",
                OutboxStatus.PENDING,
                0,
                now,
                now,
                null,
                null);
    }

    /** 从持久化数据还原事件。 */
    public static OutboxEvent reconstitute(
            UUID id,
            UUID workspaceId,
            String aggregateType,
            UUID aggregateId,
            String eventType,
            String payload,
            OutboxStatus status,
            int attempts,
            OffsetDateTime availableAt,
            OffsetDateTime createdAt) {
        return new OutboxEvent(
                id,
                workspaceId,
                aggregateType,
                aggregateId,
                eventType,
                payload,
                status,
                attempts,
                availableAt,
                createdAt,
                null,
                null);
    }
    /** 显式传递原请求追踪标识，历史缺失值以本对象身份回退，不伪造原 HTTP 关联。 */
    public OutboxEvent withTrace(String requestId, String traceId) {
        return new OutboxEvent(
                id,
                workspaceId,
                aggregateType,
                aggregateId,
                eventType,
                payload,
                status,
                attempts,
                availableAt,
                createdAt,
                requestId,
                traceId);
    }
}
