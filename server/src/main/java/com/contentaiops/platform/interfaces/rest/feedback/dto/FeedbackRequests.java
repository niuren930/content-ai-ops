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
    private FeedbackRequests() {}

    public record Create(
            @NotNull UUID assetId,
            @NotNull UUID versionId,
            UUID releaseId,
            UUID claimId,
            @NotBlank @Size(max = 512) String scenario,
            @NotBlank @Size(max = 4000) String content) {}

    public record Triage(@NotNull @PositiveOrZero Long lockVersion, @NotBlank @Size(max = 4000) String note) {}

    public record Act(
            @NotNull @PositiveOrZero Long lockVersion,
            @NotBlank @Pattern(regexp = "REVISION|NEXT_ROUND|NO_ACTION") String actionType,
            @NotBlank @Size(max = 2000) String summary,
            UUID targetAssetId,
            UUID planId,
            @Size(max = 512) String requirementTitle,
            @Size(max = 64) String requirementType,
            @Min(1) @Max(100) Integer quantity,
            OffsetDateTime deadlineAt) {}

    public record Resolution(
            @NotNull @PositiveOrZero Long lockVersion, @NotBlank @Size(max = 4000) String resolution) {}

    public record Reason(@NotNull @PositiveOrZero Long lockVersion, @NotBlank @Size(max = 4000) String reason) {}
}
