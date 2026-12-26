package com.contentaiops.platform.application.workspace;

import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import java.util.Set;
import java.util.UUID;

/** 空间级业务读授权与受派制作/审核范围分开，管理员身份不扩张范围。 */
public final class ContentScope {
    /** 工具类不允许实例化。 */
    private ContentScope() {}

    /** 返回内容读取范围受限的操作人 ID；运营/发布/查看角色可读全部内容并返回 null。 */
    public static UUID restrictedActor(WorkspaceContext context) {
        return context.membership().roles().stream()
                        .anyMatch(
                                Set.of(WorkspaceRole.OPERATOR, WorkspaceRole.PUBLISHER, WorkspaceRole.VIEWER)::contains)
                ? null
                : context.actorId();
    }

    /** 返回制作写入范围受限的操作人 ID；仅运营角色可写全部资产，其余角色返回本人 ID。 */
    public static UUID restrictedWriter(WorkspaceContext context) {
        return context.membership().roles().contains(WorkspaceRole.OPERATOR) ? null : context.actorId();
    }
}
