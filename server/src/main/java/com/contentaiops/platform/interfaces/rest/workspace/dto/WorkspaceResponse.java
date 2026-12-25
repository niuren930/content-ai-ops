package com.contentaiops.platform.interfaces.rest.workspace.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

import com.contentaiops.platform.domain.workspace.Workspace;

/** 工作空间响应 DTO。 */
public record WorkspaceResponse(UUID id, String name, String timezone, OffsetDateTime createdAt) {
    public static WorkspaceResponse from(Workspace workspace) {
        return new WorkspaceResponse(workspace.id(), workspace.name(), workspace.timezone(), workspace.createdAt());
    }
}
