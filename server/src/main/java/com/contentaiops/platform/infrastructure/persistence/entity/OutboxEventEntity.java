package com.contentaiops.platform.infrastructure.persistence.entity;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Outbox 事件持久化实体，对应 outbox_event 表。 */
public class OutboxEventEntity {
    /** 事件主键。 */
    private UUID id;
    /** 所属工作空间 ID。 */
    private UUID workspaceId;
    /** 聚合类型。 */
    private String aggregateType;
    /** 聚合主键。 */
    private UUID aggregateId;
    /** 事件类型。 */
    private String eventType;
    /** JSON 事件载荷。 */
    private String payload;
    /** 中继状态。 */
    private String status;
    /** 中继尝试次数。 */
    private int attempts;
    /** 下次可领取时间。 */
    private OffsetDateTime availableAt;
    /** 创建时间。 */
    private OffsetDateTime createdAt;

    /** 获取事件主键。 */
    public UUID getId() {
        return id;
    }

    /** 设置事件主键。 */
    public void setId(UUID id) {
        this.id = id;
    }

    /** 获取工作空间 ID。 */
    public UUID getWorkspaceId() {
        return workspaceId;
    }

    /** 设置工作空间 ID。 */
    public void setWorkspaceId(UUID workspaceId) {
        this.workspaceId = workspaceId;
    }

    /** 获取聚合类型。 */
    public String getAggregateType() {
        return aggregateType;
    }

    /** 设置聚合类型。 */
    public void setAggregateType(String aggregateType) {
        this.aggregateType = aggregateType;
    }

    /** 获取聚合主键。 */
    public UUID getAggregateId() {
        return aggregateId;
    }

    /** 设置聚合主键。 */
    public void setAggregateId(UUID aggregateId) {
        this.aggregateId = aggregateId;
    }

    /** 获取事件类型。 */
    public String getEventType() {
        return eventType;
    }

    /** 设置事件类型。 */
    public void setEventType(String eventType) {
        this.eventType = eventType;
    }

    /** 获取事件载荷。 */
    public String getPayload() {
        return payload;
    }

    /** 设置事件载荷。 */
    public void setPayload(String payload) {
        this.payload = payload;
    }

    /** 获取中继状态。 */
    public String getStatus() {
        return status;
    }

    /** 设置中继状态。 */
    public void setStatus(String status) {
        this.status = status;
    }

    /** 获取尝试次数。 */
    public int getAttempts() {
        return attempts;
    }

    /** 设置尝试次数。 */
    public void setAttempts(int attempts) {
        this.attempts = attempts;
    }

    /** 获取下次可领取时间。 */
    public OffsetDateTime getAvailableAt() {
        return availableAt;
    }

    /** 设置下次可领取时间。 */
    public void setAvailableAt(OffsetDateTime availableAt) {
        this.availableAt = availableAt;
    }

    /** 获取创建时间。 */
    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    /** 设置创建时间。 */
    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }
    /** 发起当前处理流程的请求标识，历史数据允许为空。 */
    private String requestId;
    /** 发起当前处理流程的链路标识，重试时保持。 */
    private String traceId;
    /** 获取原请求标识。 */
    public String getRequestId() {
        return requestId;
    }
    /** 设置原请求标识。 */
    public void setRequestId(String requestId) {
        this.requestId = requestId;
    }
    /** 获取原链路标识。 */
    public String getTraceId() {
        return traceId;
    }
    /** 设置原链路标识。 */
    public void setTraceId(String traceId) {
        this.traceId = traceId;
    }
}
