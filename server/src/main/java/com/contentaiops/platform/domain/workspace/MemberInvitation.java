package com.contentaiops.platform.domain.workspace;

import java.time.OffsetDateTime;
import java.util.Set;
import java.util.UUID;

/**
 * 绑定账号的一次性邀请，接受前不产生任何空间权限。
 * @param id 签发标识，重新签发必须更换
 * @param workspaceId 目标空间
 * @param workspaceName 受邀人核对的空间名称
 * @param recipientId 指定受邀账号
 * @param username 受邀用户名
 * @param issuerId 签发管理员
 * @param roles 冻结的角色组合
 * @param audienceGroups 冻结的受众范围
 * @param issuedAt 签发时刻
 * @param expiresAt 有效期上界，不含该时刻
 */
public record MemberInvitation(
        UUID id,
        UUID workspaceId,
        String workspaceName,
        UUID recipientId,
        String username,
        UUID issuerId,
        Set<WorkspaceRole> roles,
        Set<String> audienceGroups,
        OffsetDateTime issuedAt,
        OffsetDateTime expiresAt) {
    /** 每次签发固定有效七天。 */
    private static final int VALID_DAYS = 7;

    /** 拒绝空角色或所有者身份，并与成员复用同一受众规范。 */
    public MemberInvitation {
        roles = Set.copyOf(roles);
        if (roles.isEmpty() || roles.contains(WorkspaceRole.OWNER))
            throw new IllegalArgumentException("邀请必须指定角色且不能授予所有者身份");
        audienceGroups = WorkspaceMembership.normalizeAudiences(audienceGroups);
    }

    /** 每次生成新标识，受邀账号与授权范围不得由接受方修改。 */
    public static MemberInvitation issue(
            UUID workspaceId,
            String workspaceName,
            UUID recipientId,
            String username,
            UUID issuerId,
            Set<WorkspaceRole> roles,
            Set<String> audiences,
            OffsetDateTime now) {
        return new MemberInvitation(
                UUID.randomUUID(),
                workspaceId,
                workspaceName,
                recipientId,
                username,
                issuerId,
                roles,
                audiences,
                now,
                now.plusDays(VALID_DAYS));
    }

    /** 到期瞬间旧邀请立即失效。 */
    public boolean expiredAt(OffsetDateTime now) {
        return !now.isBefore(expiresAt);
    }
}
