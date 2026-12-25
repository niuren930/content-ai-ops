package com.contentaiops.platform.interfaces.rest.workspace.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 创建工作空间请求 DTO。 */
public record CreateWorkspaceRequest(@NotBlank @Size(max = 160) String name,
        @NotBlank @Size(max = 64) String timezone) {
}
