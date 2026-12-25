package com.contentaiops.platform.application.audit;

import com.contentaiops.platform.application.port.out.audit.AuditEventRepository;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.audit.AuditEvent;
import com.contentaiops.platform.domain.audit.AuditOutcome;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 统一生成带请求上下文的审计记录。
 *
 * <p>成功事件加入调用方事务（业务回滚则审计回滚）；拒绝事件独立提交，避免被权限异常回滚。
 */
@Service
public class AuditService {
    private final AuditEventRepository repository;
    private final Clock clock;

    /** 创建审计服务并注入持久化仓储和时钟。 */
    public AuditService(AuditEventRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /** 记录随业务事务提交的成功事件。 */
    public void recordSuccess(AuditContext context, AuditAction action, String objectType, UUID objectId) {
        repository.record(event(context, action, objectType, objectId, AuditOutcome.SUCCESS));
    }

    /**
     * 记录只读用例的成功事件。
     *
     * <p>只读查询与审计写入使用独立事务，避免在只读事务中插入数据库，也避免审计写入把查询事务升级为读写事务。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordReadSuccess(AuditContext context, AuditAction action, String objectType, UUID objectId) {
        repository.record(event(context, action, objectType, objectId, AuditOutcome.SUCCESS));
    }

    /** 拒绝事件必须独立提交，不能被业务权限异常回滚。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordDenied(AuditContext context, AuditAction action, String objectType, UUID objectId) {
        repository.record(event(context, action, objectType, objectId, AuditOutcome.DENIED));
    }

    /** 组装完整审计事件，并注入统一时间与请求追踪信息。 */
    private AuditEvent event(
            AuditContext context, AuditAction action, String objectType, UUID objectId, AuditOutcome outcome) {
        return new AuditEvent(
                UUID.randomUUID(),
                context.workspaceId(),
                context.actorUserId(),
                context.subject(),
                action,
                objectType,
                objectId,
                outcome,
                context.request().requestId(),
                context.request().traceId(),
                OffsetDateTime.now(clock));
    }
}
