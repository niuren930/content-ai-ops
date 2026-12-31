package com.contentaiops.platform.interfaces.rest.workspace.dto;

import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.domain.workspace.WorkspaceMode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 创建工作空间请求 DTO。 */
public record CreateWorkspaceRequest(
        @NotBlank(message = ErrorMessages.WORKSPACE_NAME_REQUIRED)
                @Size(max = 160, message = ErrorMessages.WORKSPACE_NAME_SIZE)
                String name,
        @NotBlank(message = ErrorMessages.TIMEZONE_REQUIRED) @Size(max = 64, message = ErrorMessages.TIMEZONE_SIZE)
                String timezone,
        /** 旧客户端省略时保留完整功能。 */
        WorkspaceMode mode,
        /** 仅创建者显式选择时追加制作人身份。 */
        boolean joinAsProducer) {
    /** 兼容未指定模式的请求。 */
    public CreateWorkspaceRequest {
        if (mode == null) mode = WorkspaceMode.ENTERPRISE;
    }
}
