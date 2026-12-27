package com.contentaiops.platform.interfaces.rest.workspace.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.util.Set;

/** 使用读取到的并发版本一次性更新成员角色和状态。 */
public record UpdateMemberRequest(
        @NotEmpty @Size(max = 8) Set<@NotBlank String> roles,
        @Size(max = 64) Set<@NotBlank String> deniedPermissions,
        @NotNull @Pattern(regexp = "ACTIVE|DISABLED") String status,
        @NotNull @PositiveOrZero Long lockVersion) {}
