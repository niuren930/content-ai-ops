package com.contentaiops.platform.interfaces.rest.workspace.dto;

import com.contentaiops.platform.domain.workspace.AudienceAction;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/**
 * 批量变更同一受众组，名单按账号唯一。
 * @param audience 目标组名，区分大小写
 * @param action 加入或移出
 * @param members 逐成员的并发检查快照
 */
public record ChangeAudiencesRequest(
        @NotBlank @Size(max = 160) String audience,
        @NotNull AudienceAction action,
        @NotNull @Size(min = 1, max = 100) List<@Valid @NotNull Target> members) {
    /**
     * 成员标识与版本。
     * @param userId 当前空间成员账号标识
     * @param lockVersion 成员配置版本
     */
    public record Target(@NotNull UUID userId, @NotNull @PositiveOrZero Long lockVersion) {}
}
