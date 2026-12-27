package com.contentaiops.platform.infrastructure.persistence.repository;

import com.contentaiops.platform.application.port.out.audit.AuditEventRepository;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.audit.AuditEvent;
import com.contentaiops.platform.domain.audit.AuditOutcome;
import com.contentaiops.platform.infrastructure.mapper.AuditEventMapper;
import com.contentaiops.platform.infrastructure.monitoring.OperationalMetrics;
import com.contentaiops.platform.infrastructure.persistence.entity.AuditEventEntity;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Repository;

/** 审计事件持久化适配器。 */
@Repository
public class AuditEventRepositoryImpl implements AuditEventRepository {
    /** 跟随当前事务提交的低基数观测。 */
    private final OperationalMetrics metrics;

    private final AuditEventMapper mapper;

    /** 创建审计事件持久化适配器并注入 Mapper。 */
    public AuditEventRepositoryImpl(AuditEventMapper mapper, OperationalMetrics metrics) {
        this.metrics = metrics;
        this.mapper = mapper;
    }

    /** 将领域审计事件写入数据库。 */
    @Override
    public void record(AuditEvent event) {
        AuditEventEntity entity = new AuditEventEntity();
        entity.setId(event.id());
        entity.setWorkspaceId(event.workspaceId());
        entity.setActorUserId(event.actorUserId());
        entity.setSubject(event.subject());
        entity.setAction(event.action().name());
        entity.setObjectType(event.objectType());
        entity.setObjectId(event.objectId());
        entity.setOutcome(event.outcome().name());
        entity.setRequestId(event.requestId());
        entity.setTraceId(event.traceId());
        entity.setCreatedAt(event.createdAt());
        mapper.insert(entity);
        metrics.audit(event.outcome());
    }

    /** 按工作空间和分页窗口查询最近审计事件。 */
    @Override
    public List<AuditEvent> findByWorkspace(UUID workspaceId, long offset, int limit) {
        return mapper.selectRecentByWorkspace(workspaceId, offset, limit).stream()
                .map(this::toDomain)
                .toList();
    }

    /** 将审计事件实体还原为领域对象。 */
    private AuditEvent toDomain(AuditEventEntity entity) {
        return new AuditEvent(
                entity.getId(),
                entity.getWorkspaceId(),
                entity.getActorUserId(),
                entity.getSubject(),
                AuditAction.valueOf(entity.getAction()),
                entity.getObjectType(),
                entity.getObjectId(),
                AuditOutcome.valueOf(entity.getOutcome()),
                entity.getRequestId(),
                entity.getTraceId(),
                entity.getCreatedAt());
    }
}
