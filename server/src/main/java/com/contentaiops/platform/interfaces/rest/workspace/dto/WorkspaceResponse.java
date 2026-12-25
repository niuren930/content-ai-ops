package com.contentaiops.platform.interfaces.rest.workspace.dto;

import com.contentaiops.platform.domain.workspace.Workspace;
import java.time.OffsetDateTime;
import java.util.UUID;

/** 工作空间响应 DTO。 */
public record WorkspaceResponse(UUID id, String name, String timezone, OffsetDateTime createdAt) {
    public static WorkspaceResponse from(Workspace workspace) {
        return new WorkspaceResponse(workspace.id(), workspace.name(), workspace.timezone(), workspace.createdAt());
    }
}
