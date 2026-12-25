package com.contentaiops.platform.interfaces.rest.workspace.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

import com.contentaiops.platform.domain.audit.AuditEvent;

/** 审计事件响应 DTO。 */
public record AuditEventResponse(UUID id, UUID workspaceId, UUID actorUserId, String subject, String action,
        String objectType, UUID objectId, String outcome, String requestId, String traceId, OffsetDateTime createdAt) {
    public static AuditEventResponse from(AuditEvent event) {
        return new AuditEventResponse(event.id(), event.workspaceId(), event.actorUserId(), event.subject(),
                event.action(), event.objectType(), event.objectId(), event.outcome(), event.requestId(),
                event.traceId(), event.createdAt());
    }
}
