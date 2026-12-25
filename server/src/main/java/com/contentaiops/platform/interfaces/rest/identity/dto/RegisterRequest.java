package com.contentaiops.platform.interfaces.rest.identity.dto;

import com.contentaiops.platform.application.error.ErrorMessages;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 注册请求 DTO。 */
public record RegisterRequest(
        @NotBlank(message = ErrorMessages.USERNAME_REQUIRED)
                @Size(min = 3, max = 160, message = ErrorMessages.USERNAME_SIZE)
                String username,
        @NotBlank(message = ErrorMessages.PASSWORD_REQUIRED)
                @Size(min = 8, max = 128, message = ErrorMessages.PASSWORD_SIZE)
                String password,
        @NotBlank(message = ErrorMessages.DISPLAY_NAME_REQUIRED)
                @Size(min = 1, max = 160, message = ErrorMessages.DISPLAY_NAME_SIZE)
                String displayName) {}
