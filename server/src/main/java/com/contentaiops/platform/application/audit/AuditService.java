package com.contentaiops.platform.application.audit;

import java.util.UUID;
import com.contentaiops.platform.application.port.out.audit.AuditEventRepository;
import com.contentaiops.platform.security.RequestContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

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

    /** 拒绝事件必须独立提交，不能被业务权限异常回滚。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordDenied(UUID workspaceId, UUID actorUserId, String subject, String action, String objectType,
            UUID objectId) {
        record(workspaceId, actorUserId, subject, action, objectType, objectId, "DENIED");
    }
}

