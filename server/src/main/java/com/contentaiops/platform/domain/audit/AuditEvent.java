package com.contentaiops.platform.domain.audit;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 审计事件领域对象。 */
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
