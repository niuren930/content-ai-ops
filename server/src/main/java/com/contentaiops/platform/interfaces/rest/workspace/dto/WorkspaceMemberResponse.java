package com.contentaiops.platform.interfaces.rest.workspace.dto;

import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/** 工作空间成员响应 DTO。 */
public record WorkspaceMemberResponse(
        UUID workspaceId,
        UUID userId,
        String username,
        String displayName,
        String roleCode,
        String status,
        List<String> roles,
        List<String> permissions,
        List<String> audienceGroups,
        List<String> deniedPermissions,
        /** 是否可跨归属处理资产，保持内置运营角色的原有范围。 */
        boolean workspaceAssetWrite,
        /** 是否同时具有空间级清单与领取读取范围，待领名单另查成员管理权限。 */
        boolean canReadTargetProgress,
        /** 成员在该空间的组织归属，未分配时为空。 */
        UUID unitId,
        long lockVersion) {
    /** 将领域成员关系转换为 REST 响应 DTO。 */
    public static WorkspaceMemberResponse from(WorkspaceMembership membership) {
        return new WorkspaceMemberResponse(
                membership.workspaceId(),
                membership.userId(),
                membership.username(),
                membership.displayName(),
                membership.roleCode().name(),
                membership.status().name(),
                membership.roles().stream().sorted().map(WorkspaceRole::name).toList(),
                // 仅输出该成员实际拥有的权限，供客户端控制操作入口；服务端仍会独立鉴权
                Arrays.stream(WorkspacePermission.values())
                        .filter(membership::allows)
                        .map(Enum::name)
                        .toList(),
                membership.audienceGroups().stream().sorted().toList(),
                membership.deniedPermissions().stream().map(Enum::name).sorted().toList(),
                membership.allows(WorkspacePermission.ASSET_WRITE)
                        && membership.broadWrite(WorkspacePermission.ASSET_WRITE),
                membership.broadRead(WorkspacePermission.CLAIM_READ)
                        && membership.broadRead(WorkspacePermission.RELEASE_READ),
                membership.unitId(),
                membership.lockVersion());
    }
}
