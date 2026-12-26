package com.contentaiops.platform.interfaces.rest.workspace.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.util.Set;

/** 使用成员配置并发版本替换显式受众组。 */
public record UpdateAudiencesRequest(
        @NotNull @Size(max = 100)
                Set<@jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 160) String>
                        audienceGroups,
        @NotNull @PositiveOrZero Long lockVersion) {}
