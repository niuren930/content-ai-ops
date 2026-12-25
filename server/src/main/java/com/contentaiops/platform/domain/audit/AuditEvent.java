package com.contentaiops.platform.domain.audit;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * 审计事件领域对象。
 *
 * @param id 审计事件 ID
 * @param workspaceId 所属工作空间 ID，平台级事件可为空
 * @param actorUserId 实际操作人 ID，系统事件可为空
 * @param subject 操作主体展示标识
 * @param action 审计动作
 * @param objectType 操作对象类型
 * @param objectId 操作对象 ID
 * @param outcome 操作结果
 * @param requestId 请求追踪 ID
 * @param traceId 链路追踪 ID
 * @param createdAt 事件发生时间
 */
public record AuditEvent(
        UUID id,
        UUID workspaceId,
        UUID actorUserId,
        String subject,
        AuditAction action,
        String objectType,
        UUID objectId,
        AuditOutcome outcome,
        String requestId,
        String traceId,
        OffsetDateTime createdAt) {}
