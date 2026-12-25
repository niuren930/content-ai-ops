package com.contentaiops.platform.application.port.out.audit;

import java.util.List;
import java.util.UUID;

import com.contentaiops.platform.domain.audit.AuditEvent;

/** 审计事件持久化端口。 */
public interface AuditEventRepository {
    void record(UUID workspaceId, UUID actorUserId, String subject, String action, String objectType,
            UUID objectId, String outcome, String requestId, String traceId);

    List<AuditEvent> findByWorkspace(UUID workspaceId, int limit);
}
