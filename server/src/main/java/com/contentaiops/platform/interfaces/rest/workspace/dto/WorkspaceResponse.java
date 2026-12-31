package com.contentaiops.platform.interfaces.rest.workspace.dto;

import com.contentaiops.platform.domain.workspace.Workspace;
import com.contentaiops.platform.domain.workspace.WorkspaceFeature;
import com.contentaiops.platform.domain.workspace.WorkspaceMode;
import java.time.OffsetDateTime;
import java.util.UUID;

/** 工作空间响应 DTO。 */
public record WorkspaceResponse(
        UUID id,
        String name,
        String timezone,
        OffsetDateTime createdAt,
        /** 当前模式。 */
        WorkspaceMode mode,
        /** 实际启用的业务模块。 */
        java.util.List<WorkspaceFeature> enabledFeatures,
        /** 设置的并发版本。 */
        long lockVersion,
        /** 创建时使用的行业模板，通用空间为空。 */
        String templateCode) {
    /** 将领域工作空间转换为 REST 响应 DTO。 */
    public static WorkspaceResponse from(Workspace workspace) {
        return new WorkspaceResponse(
                workspace.id(),
                workspace.name(),
                workspace.timezone(),
                workspace.createdAt(),
                workspace.mode(),
                workspace.enabledFeatures().stream().sorted().toList(),
                workspace.lockVersion(),
                workspace.templateCode());
    }
}
