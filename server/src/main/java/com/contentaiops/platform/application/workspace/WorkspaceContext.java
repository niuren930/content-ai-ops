package com.contentaiops.platform.application.workspace;

import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import java.util.UUID;

/** 已完成成员与权限校验的工作空间作用域，后续读写和审计都从该上下文取租户与操作人。 */
public record WorkspaceContext(UUID workspaceId, UUID actorId, WorkspaceMembership membership) {}
