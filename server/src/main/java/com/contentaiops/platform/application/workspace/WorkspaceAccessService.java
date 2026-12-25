package com.contentaiops.platform.application.workspace;

import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.common.ApiExceptions;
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
    public WorkspaceMembership require(UUID workspaceId, UUID userId, WorkspacePermission permission) {
        WorkspaceMembership membership = repository
                .findMembership(workspaceId, userId)
                .filter(WorkspaceMembership::isActive)
                .orElse(null);
        if (membership == null) {
            audit.recordDenied(
                    workspaceId, userId, userId.toString(), AuditAction.WORKSPACE_ACCESS, "Workspace", workspaceId);
            throw new ApiExceptions.Forbidden("User is not an active member of this workspace");
        }
        if (!membership.roleCode().allows(permission)) {
            audit.recordDenied(
                    workspaceId, userId, membership.username(), AuditAction.WORKSPACE_ACTION, "Workspace", workspaceId);
            throw new ApiExceptions.Forbidden("Role is not allowed for this action");
        }
        return membership;
    }
}
