package com.contentaiops.platform.application.audit;

import com.contentaiops.platform.application.context.RequestMetadata;
import java.util.UUID;

/** 一次审计事件的主体、租户与请求上下文。 */
public record AuditContext(UUID workspaceId, UUID actorUserId, String subject, RequestMetadata request) {
    public static AuditContext actor(UUID workspaceId, UUID actorUserId, RequestMetadata request) {
        return new AuditContext(workspaceId, actorUserId, actorUserId.toString(), request);
    }

    public static AuditContext subject(UUID workspaceId, UUID actorUserId, String subject, RequestMetadata request) {
        return new AuditContext(workspaceId, actorUserId, subject, request);
    }
}
