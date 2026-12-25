package com.contentaiops.platform.domain.audit;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 审计事件领域对象。 */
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
