package com.contentaiops.platform.interfaces.rest.identity.dto;

import com.contentaiops.platform.application.error.ErrorMessages;
import jakarta.validation.constraints.NotBlank;

/** 登录请求 DTO。 */
public record LoginRequest(
        @NotBlank(message = ErrorMessages.USERNAME_REQUIRED) String username,
        @NotBlank(message = ErrorMessages.PASSWORD_REQUIRED) String password) {}
