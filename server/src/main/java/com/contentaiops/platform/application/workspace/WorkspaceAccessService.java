package com.contentaiops.platform.application.workspace;

import java.util.Set;
import java.util.UUID;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.common.ApiExceptions;
import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import org.springframework.stereotype.Service;

@Service
/** 集中执行工作空间成员关系和角色权限校验。 */
public class WorkspaceAccessService {
    private final WorkspaceRepository repository;
    private final AuditService audit;

    /** 创建权限服务并注入成员仓储和审计服务。 */
    public WorkspaceAccessService(WorkspaceRepository repository, AuditService audit) {
        this.repository = repository;
        this.audit = audit;
    }

    /** 要求用户是活跃成员，并且角色属于允许集合；拒绝时写入审计。 */
    public WorkspaceMembership require(UUID workspaceId, UUID userId, Set<WorkspaceRole> allowedRoles) {
        WorkspaceMembership membership = repository.findMembership(workspaceId, userId)
                .filter(item -> "ACTIVE".equals(item.status()))
                .orElse(null);
        if (membership == null) {
            audit.recordDenied(workspaceId, userId, userId.toString(), "WORKSPACE_ACCESS", "Workspace", workspaceId);
            throw new ApiExceptions.Forbidden("User is not an active member of this workspace");
        }
        if (allowedRoles != null && !allowedRoles.isEmpty() && !allowedRoles.contains(membership.roleCode())) {
            audit.recordDenied(workspaceId, userId, membership.username(), "WORKSPACE_ACTION", "Workspace", workspaceId);
            throw new ApiExceptions.Forbidden("Role is not allowed for this action");
        }
        return membership;
    }
}

