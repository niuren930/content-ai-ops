package com.contentaiops.platform.interfaces.rest.workspace.dto;

import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import java.util.UUID;

/** 工作空间成员响应 DTO。 */
public record WorkspaceMemberResponse(
        UUID workspaceId, UUID userId, String username, String displayName, String roleCode, String status) {
    /** 将领域成员关系转换为 REST 响应 DTO。 */
    public static WorkspaceMemberResponse from(WorkspaceMembership membership) {
        return new WorkspaceMemberResponse(
                membership.workspaceId(),
                membership.userId(),
                membership.username(),
                membership.displayName(),
                membership.roleCode().name(),
                membership.status().name());
    }
}
