package com.contentaiops.platform.interfaces.rest.workspace.dto;

import com.contentaiops.platform.domain.audit.AuditEvent;
import java.time.OffsetDateTime;
import java.util.UUID;

/** 审计事件响应 DTO。 */
public record AuditEventResponse(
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
    /** 将领域审计事件转换为 REST 响应 DTO。 */
    public static AuditEventResponse from(AuditEvent event) {
        return new AuditEventResponse(
                event.id(),
                event.workspaceId(),
                event.actorUserId(),
                event.subject(),
                event.action().name(),
                event.objectType(),
                event.objectId(),
                event.outcome().name(),
                event.requestId(),
                event.traceId(),
                event.createdAt());
    }
}
