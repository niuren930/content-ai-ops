package com.contentaiops.platform.application.audit;

import com.contentaiops.platform.application.context.RequestMetadata;
import java.util.UUID;

/**
 * 一次审计事件的主体、租户与请求上下文。
 *
 * @param workspaceId 所属工作空间 ID
 * @param actorUserId 实际操作人 ID
 * @param subject 操作主体展示标识
 * @param request 请求追踪元数据
 */
public record AuditContext(UUID workspaceId, UUID actorUserId, String subject, RequestMetadata request) {
    /** 使用操作人 ID 作为审计主体创建上下文。 */
    public static AuditContext actor(UUID workspaceId, UUID actorUserId, RequestMetadata request) {
        return new AuditContext(workspaceId, actorUserId, actorUserId.toString(), request);
    }

    /** 使用显式主体名称创建审计上下文。 */
    public static AuditContext subject(UUID workspaceId, UUID actorUserId, String subject, RequestMetadata request) {
        return new AuditContext(workspaceId, actorUserId, subject, request);
    }
}
