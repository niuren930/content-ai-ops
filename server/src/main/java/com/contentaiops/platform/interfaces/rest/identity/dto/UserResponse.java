package com.contentaiops.platform.interfaces.rest.identity.dto;

import com.contentaiops.platform.domain.identity.UserStatus;
import com.contentaiops.platform.domain.identity.UserSummary;
import java.util.UUID;

/** 用户公开信息响应 DTO。 */
public record UserResponse(UUID id, String username, String displayName, UserStatus status) {
    /** 将脱敏用户摘要转换为 REST 响应 DTO。 */
    public static UserResponse from(UserSummary user) {
        return new UserResponse(user.id(), user.username(), user.displayName(), user.status());
    }
}
