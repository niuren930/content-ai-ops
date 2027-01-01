package com.contentaiops.platform.interfaces.rest.feedback.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.UUID;

/** 反馈登记与处置请求。 */
public final class FeedbackRequests {
    /** 工具类不允许实例化。 */
    private FeedbackRequests() {}

    /** 反馈登记请求：绑定资产版本，可选关联发布清单与领取记录。 */
    public record Create(
            @NotNull UUID assetId,
            @NotNull UUID versionId,
            UUID releaseId,
            UUID claimId,
            @NotBlank @Size(max = 512) String scenario,
            @NotBlank @Size(max = 4000) String content) {}

    /** 反馈分流请求：携带并发版本号与分流备注。 */
    public record Triage(@NotNull @PositiveOrZero Long lockVersion, @NotBlank @Size(max = 4000) String note) {}

    /** 反馈处置请求：指定行动类型、摘要及修订资产或下一轮需求参数。 */
    public record Act(
            @NotNull @PositiveOrZero Long lockVersion,
            @NotBlank @Pattern(regexp = "REVISION|NEXT_ROUND|NO_ACTION") String actionType,
            @NotBlank @Size(max = 2000) String summary,
            UUID targetAssetId,
            UUID planId,
            @Size(max = 512) String requirementTitle,
            @Size(max = 64) String requirementType,
            /** 转下一轮时的资料类型字段条件，其他行动不使用。 */
            java.util.Map<String, String> matchFields,
            @Min(1) @Max(100) Integer quantity,
            OffsetDateTime deadlineAt) {}

    /** 反馈关闭请求：携带并发版本号与解决结果。 */
    public record Resolution(
            @NotNull @PositiveOrZero Long lockVersion, @NotBlank @Size(max = 4000) String resolution) {}

    /** 反馈不采纳或重开请求：携带并发版本号与原因。 */
    public record Reason(@NotNull @PositiveOrZero Long lockVersion, @NotBlank @Size(max = 4000) String reason) {}
}
