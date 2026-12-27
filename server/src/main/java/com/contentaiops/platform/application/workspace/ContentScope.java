package com.contentaiops.platform.application.workspace;

import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 空间级业务读授权与受派制作/审核范围分开，管理员身份不扩张范围。 */
public final class ContentScope {
    /** 工具类不允许实例化。 */
    private ContentScope() {}

    /** 返回内容读取范围受限的操作人 ID；运营/发布/查看角色可读全部内容并返回 null。 */
    public static UUID restrictedActor(WorkspaceContext context) {
        return context.membership().hasBroadReadRole() ? null : context.actorId();
    }

    /** 根据角色与权限汇总制作单列表读取范围标识（ALL 或逗号分隔的角色范围）。 */
    public static String workOrderScope(WorkspaceMembership membership) {
        if (membership.roles().contains(WorkspaceRole.OPERATOR)
                || membership.roles().contains(WorkspaceRole.VIEWER)) {
            return "ALL";
        }
        List<String> scopes = new ArrayList<>();
        if (membership.allows(WorkspacePermission.WORK_ORDER_EXECUTE)) scopes.add("ASSIGNEE");
        if (membership.allows(WorkspacePermission.WORK_ORDER_REVIEW)) scopes.add("REVIEWER");
        if (membership.allows(WorkspacePermission.ASSET_PUBLISH)) scopes.add("PUBLISHER");
        return String.join(",", scopes);
    }

    /** 返回制作写入范围受限的操作人 ID；仅运营角色可写全部资产，其余角色返回本人 ID。 */
    public static UUID restrictedWriter(WorkspaceContext context) {
        return context.membership().roles().contains(WorkspaceRole.OPERATOR) ? null : context.actorId();
    }
}
