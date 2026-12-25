package com.contentaiops.platform.interfaces.rest.identity.dto;

import jakarta.validation.constraints.NotBlank;

/** 登录请求 DTO。 */
public record LoginRequest(@NotBlank String username, @NotBlank String password) {
}
