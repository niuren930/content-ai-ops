package com.contentaiops.platform.domain.workspace;

import java.util.UUID;

/**
 * 用户在工作空间中的成员关系。
 *
 * @param workspaceId 工作空间 ID
 * @param userId 用户 ID
 * @param username 用户登录名
 * @param displayName 用户展示名称
 * @param roleCode 成员角色
 * @param status 成员状态
 */
public record WorkspaceMembership(
        UUID workspaceId,
        UUID userId,
        String username,
        String displayName,
        WorkspaceRole roleCode,
        MembershipStatus status) {

    /** 成员是否有效。 */
    public boolean isActive() {
        return status == MembershipStatus.ACTIVE;
    }
}
