package com.contentaiops.platform.application.workspace;

import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import java.util.Set;
import java.util.UUID;

/** 空间级业务读授权与受派制作/审核范围分开，管理员身份不扩张范围。 */
public final class ContentScope {
    private ContentScope() {}

    public static UUID restrictedActor(WorkspaceContext context) {
        return context.membership().roles().stream()
                        .anyMatch(
                                Set.of(WorkspaceRole.OPERATOR, WorkspaceRole.PUBLISHER, WorkspaceRole.VIEWER)::contains)
                ? null
                : context.actorId();
    }

    public static UUID restrictedWriter(WorkspaceContext context) {
        return context.membership().roles().contains(WorkspaceRole.OPERATOR) ? null : context.actorId();
    }
}
