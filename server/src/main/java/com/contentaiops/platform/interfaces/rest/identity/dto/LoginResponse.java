package com.contentaiops.platform.interfaces.rest.identity.dto;

/** 登录响应 DTO。 */
public record LoginResponse(String token, UserResponse user) {
}
