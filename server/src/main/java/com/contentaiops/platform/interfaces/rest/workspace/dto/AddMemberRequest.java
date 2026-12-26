package com.contentaiops.platform.interfaces.rest.workspace.dto;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Set;

/** 添加工作空间成员请求 DTO。 */
public record AddMemberRequest(
        @NotBlank(message = ErrorMessages.MEMBER_USERNAME_REQUIRED) String username,
        @Size(max = 32, message = ErrorMessages.ROLE_SIZE) String role,
        @Size(min = 1, max = 8) Set<@NotBlank String> roles) {

    /** 归一化待分配角色集合：旧单角色字段与多角色字段必须且只能提供一个。 */
    public Set<String> assignedRoles() {
        // 两个字段同时为空或同时提供均视为非法请求
        if ((role == null) == (roles == null)) {
            throw new ApplicationExceptions.BadRequest("role 与 roles 必须且只能提供一个");
        }
        return role == null ? roles : Set.of(role);
    }
}
