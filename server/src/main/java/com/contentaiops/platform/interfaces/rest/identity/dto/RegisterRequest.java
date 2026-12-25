package com.contentaiops.platform.interfaces.rest.identity.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 注册请求 DTO。 */
public record RegisterRequest(
        @NotBlank @Size(min = 3, max = 160) String username,
        @NotBlank @Size(min = 8, max = 128) String password,
        @NotBlank @Size(min = 1, max = 160) String displayName) {}
