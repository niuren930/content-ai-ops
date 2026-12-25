package com.contentaiops.platform.interfaces.rest.workspace.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 添加工作空间成员请求 DTO。 */
public record AddMemberRequest(@NotBlank String username, @NotBlank @Size(max = 32) String role) {
}
