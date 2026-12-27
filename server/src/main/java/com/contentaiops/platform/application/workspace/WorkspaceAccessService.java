package com.contentaiops.platform.application.workspace;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** 集中执行工作空间成员关系和权限校验。 */
@Service
public class WorkspaceAccessService {
    private final WorkspaceRepository repository;
    private final AuditService audit;

    /** 创建权限服务并注入成员仓储和审计服务。 */
    public WorkspaceAccessService(WorkspaceRepository repository, AuditService audit) {
        this.repository = repository;
        this.audit = audit;
    }

    /** 要求用户是活跃成员，并且角色拥有指定权限；拒绝时写入独立提交的审计。 */
    public WorkspaceContext require(
            UUID workspaceId, UUID userId, WorkspacePermission permission, RequestMetadata request) {
        WorkspaceContext context = requireMembership(workspaceId, userId, request);
        WorkspaceMembership membership = context.membership();
        // 角色权限不足时记录拒绝审计并返回 403，不暴露具体权限清单
        if (!membership.allows(permission)) {
            audit.recordDenied(
                    AuditContext.subject(workspaceId, userId, membership.username(), request),
                    AuditAction.WORKSPACE_ACTION,
                    "Workspace",
                    workspaceId);
            throw new ApplicationExceptions.Forbidden(ErrorMessages.ROLE_FORBIDDEN);
        }
        return context;
    }

    /** 可用性投影只读查询当前成员，不产生访问事件；实际取用仍走 require 鉴权。 */
    public java.util.Optional<WorkspaceMembership> findMembership(UUID workspaceId, UUID userId) {
        return repository.findMembership(workspaceId, userId).filter(WorkspaceMembership::isActive);
    }

    /** 查询自己的空间身份不要求管理或内容权限。 */
    public WorkspaceContext requireMembership(UUID workspaceId, UUID userId, RequestMetadata request) {
        WorkspaceMembership membership = repository
                .findMembership(workspaceId, userId)
                .filter(WorkspaceMembership::isActive)
                .orElse(null);
        // 不存在成员关系或成员已停用时统一按非活跃成员拒绝，并记录访问拒绝审计
        if (membership == null) {
            audit.recordDenied(
                    AuditContext.actor(workspaceId, userId, request),
                    AuditAction.WORKSPACE_ACCESS,
                    "Workspace",
                    workspaceId);
            throw new ApplicationExceptions.Forbidden(ErrorMessages.NOT_ACTIVE_WORKSPACE_MEMBER);
        }
        return new WorkspaceContext(workspaceId, userId, membership);
    }
}
