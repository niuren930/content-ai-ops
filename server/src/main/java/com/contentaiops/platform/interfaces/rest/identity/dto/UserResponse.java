package com.contentaiops.platform.interfaces.rest.identity.dto;

import java.util.UUID;

import com.contentaiops.platform.domain.identity.UserAccount;

/** 用户公开信息响应 DTO。 */
public record UserResponse(UUID id, String username, String displayName, String status) {
    public static UserResponse from(UserAccount user) {
        return new UserResponse(user.id(), user.username(), user.displayName(), user.status());
    }
}
