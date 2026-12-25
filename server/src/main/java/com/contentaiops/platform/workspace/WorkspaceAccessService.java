package com.contentaiops.platform.workspace;

import java.util.Set;
import java.util.UUID;
import com.contentaiops.platform.audit.AuditService;
import com.contentaiops.platform.common.ApiExceptions;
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
    public WorkspaceMembership require(UUID workspaceId, UUID userId, Set<String> allowedRoles) {
        WorkspaceMembership membership = repository.findMembership(workspaceId, userId)
                .filter(item -> "ACTIVE".equals(item.status()))
                .orElse(null);
        if (membership == null) {
            audit.record(workspaceId, userId, userId.toString(), "WORKSPACE_ACCESS", "Workspace", workspaceId, "DENIED");
            throw new ApiExceptions.Forbidden("User is not an active member of this workspace");
        }
        if (allowedRoles != null && !allowedRoles.isEmpty() && !allowedRoles.contains(membership.roleCode())) {
            audit.record(workspaceId, userId, membership.username(), "WORKSPACE_ACTION", "Workspace", workspaceId, "DENIED");
            throw new ApiExceptions.Forbidden("Role is not allowed for this action");
        }
        return membership;
    }
}

