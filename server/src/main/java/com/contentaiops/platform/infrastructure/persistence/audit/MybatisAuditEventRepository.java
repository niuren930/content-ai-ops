package com.contentaiops.platform.infrastructure.persistence.audit;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Repository;

import com.contentaiops.platform.application.port.out.audit.AuditEventRepository;
import com.contentaiops.platform.domain.audit.AuditEvent;
import com.contentaiops.platform.infrastructure.persistence.entity.AuditEventEntity;
import com.contentaiops.platform.infrastructure.persistence.mapper.AuditEventMapper;

/** MyBatis-Plus 审计事件持久化适配器。 */
@Repository
public class MybatisAuditEventRepository implements AuditEventRepository {
    private final AuditEventMapper mapper;

    public MybatisAuditEventRepository(AuditEventMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public void record(UUID workspaceId, UUID actorUserId, String subject, String action, String objectType,
            UUID objectId, String outcome, String requestId, String traceId) {
        AuditEventEntity entity = new AuditEventEntity();
        entity.setId(UUID.randomUUID());
        entity.setWorkspaceId(workspaceId);
        entity.setActorUserId(actorUserId);
        entity.setSubject(subject);
        entity.setAction(action);
        entity.setObjectType(objectType);
        entity.setObjectId(objectId);
        entity.setOutcome(outcome);
        entity.setRequestId(requestId);
        entity.setTraceId(traceId);
        entity.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        mapper.insert(entity);
    }

    @Override
    public List<AuditEvent> findByWorkspace(UUID workspaceId, int limit) {
        int boundedLimit = Math.max(1, Math.min(limit, 200));
        return mapper.selectRecentByWorkspace(workspaceId, boundedLimit).stream().map(this::toDomain).toList();
    }

    private AuditEvent toDomain(AuditEventEntity entity) {
        return new AuditEvent(entity.getId(), entity.getWorkspaceId(), entity.getActorUserId(), entity.getSubject(),
                entity.getAction(), entity.getObjectType(), entity.getObjectId(), entity.getOutcome(),
                entity.getRequestId(), entity.getTraceId(), entity.getCreatedAt());
    }
}
