package com.contentaiops.platform.interfaces.rest.workspace.dto;

import com.contentaiops.platform.application.error.ErrorMessages;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 创建工作空间请求 DTO。 */
public record CreateWorkspaceRequest(
        @NotBlank(message = ErrorMessages.WORKSPACE_NAME_REQUIRED)
                @Size(max = 160, message = ErrorMessages.WORKSPACE_NAME_SIZE)
                String name,
        @NotBlank(message = ErrorMessages.TIMEZONE_REQUIRED) @Size(max = 64, message = ErrorMessages.TIMEZONE_SIZE)
                String timezone) {}
