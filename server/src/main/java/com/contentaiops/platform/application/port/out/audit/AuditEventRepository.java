package com.contentaiops.platform.application.port.out.audit;

import com.contentaiops.platform.domain.audit.AuditEvent;
import java.util.List;
import java.util.UUID;

/** 审计事件持久化端口。 */
public interface AuditEventRepository {
    /** 持久化一条审计事件。 */
    void record(AuditEvent event);

    /** 按工作空间和分页窗口查询审计事件。 */
    List<AuditEvent> findByWorkspace(UUID workspaceId, long offset, int limit);
}
