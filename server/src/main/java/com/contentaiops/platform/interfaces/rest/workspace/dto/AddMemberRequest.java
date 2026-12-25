package com.contentaiops.platform.interfaces.rest.workspace.dto;

import com.contentaiops.platform.application.error.ErrorMessages;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 添加工作空间成员请求 DTO。 */
public record AddMemberRequest(
        @NotBlank(message = ErrorMessages.MEMBER_USERNAME_REQUIRED) String username,
        @NotBlank(message = ErrorMessages.ROLE_REQUIRED) @Size(max = 32, message = ErrorMessages.ROLE_SIZE)
                String role) {}
