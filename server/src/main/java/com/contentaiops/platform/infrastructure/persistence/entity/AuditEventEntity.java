package com.contentaiops.platform.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;
import java.util.UUID;

/** MyBatis-Plus 审计事件持久化实体，对应 audit_event 表。 */
@TableName("audit_event")
public class AuditEventEntity {
    /** 主键。 */
    @TableId(type = IdType.ASSIGN_UUID)
    private UUID id;
    /** 所属工作空间 ID；注册、登录等不属于具体工作空间的事件为空。 */
    private UUID workspaceId;
    /** 实际操作人用户 ID；无登录主体的系统事件为空。 */
    private UUID actorUserId;
    /** 操作主体标识，如用户名或用户 ID 字符串。 */
    private String subject;
    /** 审计动作代码，如 AUTH_LOGIN、WORKSPACE_CREATE、ASSET_CREATE。 */
    private String action;
    /** 操作对象类型，如 User、Workspace、Membership、Asset。 */
    private String objectType;
    /** 操作对象 ID。 */
    private UUID objectId;
    /** 操作结果，如 SUCCESS、DENIED。 */
    private String outcome;
    /** 请求追踪 ID（对应 X-Request-Id 请求头）。 */
    private String requestId;
    /** 链路追踪 ID（对应 X-Trace-Id 请求头）。 */
    private String traceId;
    /** 事件发生时间。 */
    private OffsetDateTime createdAt;

    /** 获取审计事件主键。 */
    public UUID getId() {
        return id;
    }

    /** 设置审计事件主键。 */
    public void setId(UUID id) {
        this.id = id;
    }

    /** 获取所属工作空间 ID。 */
    public UUID getWorkspaceId() {
        return workspaceId;
    }

    /** 设置所属工作空间 ID。 */
    public void setWorkspaceId(UUID workspaceId) {
        this.workspaceId = workspaceId;
    }

    /** 获取操作人用户 ID。 */
    public UUID getActorUserId() {
        return actorUserId;
    }

    /** 设置操作人用户 ID。 */
    public void setActorUserId(UUID actorUserId) {
        this.actorUserId = actorUserId;
    }

    /** 获取操作主体展示标识。 */
    public String getSubject() {
        return subject;
    }

    /** 设置操作主体展示标识。 */
    public void setSubject(String subject) {
        this.subject = subject;
    }

    /** 获取审计动作代码。 */
    public String getAction() {
        return action;
    }

    /** 设置审计动作代码。 */
    public void setAction(String action) {
        this.action = action;
    }

    /** 获取操作对象类型。 */
    public String getObjectType() {
        return objectType;
    }

    /** 设置操作对象类型。 */
    public void setObjectType(String objectType) {
        this.objectType = objectType;
    }

    /** 获取操作对象 ID。 */
    public UUID getObjectId() {
        return objectId;
    }

    /** 设置操作对象 ID。 */
    public void setObjectId(UUID objectId) {
        this.objectId = objectId;
    }

    /** 获取审计结果代码。 */
    public String getOutcome() {
        return outcome;
    }

    /** 设置审计结果代码。 */
    public void setOutcome(String outcome) {
        this.outcome = outcome;
    }

    /** 获取请求追踪 ID。 */
    public String getRequestId() {
        return requestId;
    }

    /** 设置请求追踪 ID。 */
    public void setRequestId(String requestId) {
        this.requestId = requestId;
    }

    /** 获取链路追踪 ID。 */
    public String getTraceId() {
        return traceId;
    }

    /** 设置链路追踪 ID。 */
    public void setTraceId(String traceId) {
        this.traceId = traceId;
    }

    /** 获取事件发生时间。 */
    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    /** 设置事件发生时间。 */
    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
