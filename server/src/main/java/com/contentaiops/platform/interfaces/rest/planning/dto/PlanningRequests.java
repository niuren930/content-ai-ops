package com.contentaiops.platform.interfaces.rest.planning.dto;

import com.contentaiops.platform.domain.planning.RequirementStatus;
import jakarta.validation.constraints.*;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 计划、需求与覆盖接口请求体，字段约束同时供 Spring 校验和 OpenAPI 对照。 */
public final class PlanningRequests {
    /** 工具类私有构造器，禁止实例化。 */
    private PlanningRequests() {}

    /** 创建计划。 */
    public record CreatePlan(
            @NotBlank @Size(max = 512) String title,
            @NotBlank @Pattern(regexp = "INTERNAL|EXTERNAL|RESTRICTED") String purpose,
            @NotBlank @Size(max = 160) String audience,
            @NotBlank @Size(max = 160) String channel,
            @NotBlank @Size(max = 160) String region,
            @NotBlank @Size(max = 64) String timezone,
            @NotNull OffsetDateTime useFrom,
            @NotNull OffsetDateTime useUntil,
            @NotNull OffsetDateTime preparationDeadline,
            UUID ownerId) {}

    /** 修改计划配置并生成新修订。 */
    public record UpdatePlan(
            @NotNull @PositiveOrZero Long lockVersion,
            @NotBlank @Size(max = 512) String title,
            @NotBlank @Pattern(regexp = "INTERNAL|EXTERNAL|RESTRICTED") String purpose,
            @NotBlank @Size(max = 160) String audience,
            @NotBlank @Size(max = 160) String channel,
            @NotBlank @Size(max = 160) String region,
            @NotBlank @Size(max = 64) String timezone,
            @NotNull OffsetDateTime useFrom,
            @NotNull OffsetDateTime useUntil,
            @NotNull OffsetDateTime preparationDeadline,
            @NotNull UUID ownerId) {}

    /** 使用乐观锁执行状态动作。 */
    public record LockVersion(@NotNull @PositiveOrZero Long lockVersion) {}

    /** 创建计划需求。 */
    public record CreateRequirement(
            @NotBlank @Pattern(regexp = "[A-Za-z0-9._-]{1,100}") String stableKey,
            @NotBlank @Size(max = 512) String title,
            @NotBlank @Pattern(regexp = "[A-Za-z0-9._-]{1,64}") String typeCode,
            /** 业务字段精确匹配条件，修订时省略沿用原有条件。 */
            Map<String, String> matchFields,
            /** 是否禁止跨需求复用，旧客户端修订时省略沿用原值。 */
            Boolean exclusive,
            /** 行业类型须确认当前规则代次，普通类型省略。 */
            @PositiveOrZero Long bindingEpoch,
            @NotNull @Min(1) @Max(10000) Integer quantity,
            @NotNull Boolean required,
            @NotNull OffsetDateTime deadlineAt,
            @NotNull @Size(min = 1, max = 10) List<@Pattern(regexp = "[A-Z0-9_]{1,40}") String> acceptanceItems,
            @NotBlank @Size(max = 1000) String changeReason) {}

    /** 修改需求并追加不可变修订。 */
    public record UpdateRequirement(
            @NotNull @PositiveOrZero Long lockVersion,
            @NotNull RequirementStatus status,
            @NotBlank @Size(max = 512) String title,
            @NotBlank @Pattern(regexp = "[A-Za-z0-9._-]{1,64}") String typeCode,
            /** 业务字段精确匹配条件，修订时省略沿用原有条件。 */
            Map<String, String> matchFields,
            /** 是否禁止跨需求复用，旧客户端修订时省略沿用原值。 */
            Boolean exclusive,
            /** 行业类型须确认当前规则代次，普通类型省略。 */
            @PositiveOrZero Long bindingEpoch,
            @NotNull @Min(1) @Max(10000) Integer quantity,
            @NotNull Boolean required,
            @NotNull OffsetDateTime deadlineAt,
            @NotNull @Size(min = 1, max = 10) List<@Pattern(regexp = "[A-Z0-9_]{1,40}") String> acceptanceItems,
            @NotBlank @Size(max = 1000) String changeReason) {}
}
