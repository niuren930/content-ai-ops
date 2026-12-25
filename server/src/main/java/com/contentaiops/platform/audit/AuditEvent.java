package com.contentaiops.platform.audit;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 表示一条工作空间或身份操作审计事件。 */
public record AuditEvent(
        UUID id,
        UUID workspaceId,
        UUID actorUserId,
        String subject,
        String action,
        String objectType,
        UUID objectId,
        String outcome,
        String requestId,
        String traceId,
        OffsetDateTime createdAt) {
}

