package com.contentaiops.platform.audit;

import java.util.UUID;
import com.contentaiops.platform.security.RequestContext;
import org.springframework.stereotype.Service;

@Service
/** 统一生成带请求上下文的审计记录。 */
public class AuditService {
    private final AuditEventRepository repository;

    /** 创建审计服务并注入持久化仓储。 */
    public AuditService(AuditEventRepository repository) {
        this.repository = repository;
    }

    /** 记录成功或拒绝的业务动作，并自动附加 request_id 和 trace_id。 */
    public void record(UUID workspaceId, UUID actorUserId, String subject, String action, String objectType,
            UUID objectId, String outcome) {
        repository.record(workspaceId, actorUserId, subject, action, objectType, objectId, outcome,
                RequestContext.requestId(), RequestContext.traceId());
    }
}

