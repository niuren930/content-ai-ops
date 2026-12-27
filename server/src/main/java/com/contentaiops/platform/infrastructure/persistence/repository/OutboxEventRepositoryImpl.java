package com.contentaiops.platform.infrastructure.persistence.repository;

import com.contentaiops.platform.application.port.out.processing.OutboxEventRepository;
import com.contentaiops.platform.domain.processing.OutboxEvent;
import com.contentaiops.platform.domain.processing.OutboxStatus;
import com.contentaiops.platform.infrastructure.mapper.OutboxEventMapper;
import com.contentaiops.platform.infrastructure.monitoring.OperationalMetrics;
import com.contentaiops.platform.infrastructure.persistence.entity.OutboxEventEntity;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.springframework.stereotype.Repository;

/** 事务性 Outbox 事件持久化适配器。 */
@Repository
public class OutboxEventRepositoryImpl implements OutboxEventRepository {
    /** 跟随当前事务提交的低基数观测。 */
    private final OperationalMetrics metrics;

    private final OutboxEventMapper mapper;

    /** 创建 Outbox 仓储并注入 Mapper。 */
    public OutboxEventRepositoryImpl(OutboxEventMapper mapper, OperationalMetrics metrics) {
        this.metrics = metrics;
        this.mapper = mapper;
    }

    /** 在调用方事务内追加事件。 */
    @Override
    public void append(OutboxEvent event) {
        OutboxEventEntity entity = new OutboxEventEntity();
        entity.setId(event.id());
        entity.setRequestId(event.requestId());
        entity.setTraceId(event.traceId());
        entity.setWorkspaceId(event.workspaceId());
        entity.setAggregateType(event.aggregateType());
        entity.setAggregateId(event.aggregateId());
        entity.setEventType(event.eventType());
        entity.setPayload(event.payload());
        entity.setStatus(event.status().name());
        entity.setAttempts(event.attempts());
        entity.setAvailableAt(event.availableAt());
        entity.setCreatedAt(event.createdAt());
        // 事件载荷以 JSON 文本写入，SQL 中通过 CAST 转为 JSONB
        mapper.insertEvent(entity);
    }

    /** 原子领取下一条可中继事件。 */
    @Override
    public Optional<OutboxEvent> claimNext(
            String workerId, OffsetDateTime now, OffsetDateTime staleBefore, int maxAttempts) {
        return Optional.ofNullable(mapper.claimNext(workerId, now, staleBefore, maxAttempts))
                .map(this::toDomain)
                .map(event -> {
                    metrics.outbox(event, "STARTED");
                    return event;
                });
    }

    /** 标记事件成功中继。 */
    @Override
    public boolean markPublished(OutboxEvent event, OffsetDateTime now) {
        if (mapper.markPublished(event, now) != 1) return false;
        metrics.outbox(event, "PUBLISHED");
        return true;
    }

    /** 释放事件等待重试。 */
    @Override
    public void markRetry(OutboxEvent event, OffsetDateTime availableAt, String lastError) {
        if (mapper.markRetry(event, availableAt, truncateError(lastError)) == 1) metrics.outbox(event, "RETRY");
    }

    /** 标记事件永久失败。 */
    @Override
    public void markFailed(OutboxEvent event, String lastError) {
        if (mapper.markFailed(event, truncateError(lastError)) == 1) metrics.outbox(event, "FAILED");
    }

    /** 将实体还原为领域事件。 */
    private OutboxEvent toDomain(OutboxEventEntity entity) {
        return OutboxEvent.reconstitute(
                        entity.getId(),
                        entity.getWorkspaceId(),
                        entity.getAggregateType(),
                        entity.getAggregateId(),
                        entity.getEventType(),
                        entity.getPayload(),
                        OutboxStatus.valueOf(entity.getStatus()),
                        entity.getAttempts(),
                        entity.getAvailableAt(),
                        entity.getCreatedAt())
                .withTrace(entity.getRequestId(), entity.getTraceId());
    }

    /** 将错误摘要限制在数据库字段长度内。 */
    private String truncateError(String error) {
        if (error == null || error.isBlank()) {
            return null;
        }
        return error.length() <= 1000 ? error : error.substring(0, 1000);
    }
}
