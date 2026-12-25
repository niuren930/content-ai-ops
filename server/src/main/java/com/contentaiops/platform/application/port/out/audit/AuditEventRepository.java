package com.contentaiops.platform.application.port.out.audit;

import com.contentaiops.platform.domain.audit.AuditEvent;
import java.util.List;
import java.util.UUID;

/** 审计事件持久化端口。 */
public interface AuditEventRepository {
    void record(AuditEvent event);

    List<AuditEvent> findByWorkspace(UUID workspaceId, long offset, int limit);
}
