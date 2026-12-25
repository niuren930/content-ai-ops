package com.contentaiops.platform.workspace;

import java.util.Set;
import java.util.UUID;
import com.contentaiops.platform.audit.AuditService;
import com.contentaiops.platform.common.ApiExceptions;
import org.springframework.stereotype.Service;

@Service
public class WorkspaceAccessService {
    private final WorkspaceRepository repository;
    private final AuditService audit;

    public WorkspaceAccessService(WorkspaceRepository repository, AuditService audit) {
        this.repository = repository;
        this.audit = audit;
    }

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

