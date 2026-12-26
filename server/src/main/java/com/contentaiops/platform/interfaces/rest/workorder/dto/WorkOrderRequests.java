package com.contentaiops.platform.interfaces.rest.workorder.dto;

import com.contentaiops.platform.domain.asset.SourceLicense;
import com.contentaiops.platform.domain.workorder.ReviewCheck;
import com.contentaiops.platform.domain.workorder.WorkOrderPath;
import jakarta.validation.constraints.*;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 制作单、稿件和审核接口请求体。 */
public final class WorkOrderRequests {
    private WorkOrderRequests() {}

    public record Create(
            @NotNull UUID gapId,
            @NotNull UUID requirementRevisionId,
            @NotNull WorkOrderPath path,
            @NotBlank @Size(max = 512) String title,
            @NotBlank @Size(max = 1000) String formatSpec,
            @NotNull @Min(1) @Max(1) Integer quantity,
            UUID assigneeId,
            @NotNull UUID reviewerId,
            @NotNull OffsetDateTime dueAt,
            UUID targetAssetId) {}

    public record Assign(
            @NotNull @PositiveOrZero Long lockVersion,
            UUID assigneeId,
            @NotNull UUID reviewerId,
            @NotNull OffsetDateTime dueAt) {}

    public record LockVersion(@NotNull @PositiveOrZero Long lockVersion) {}

    public record Reason(@NotNull @PositiveOrZero Long lockVersion, @NotBlank @Size(max = 1000) String reason) {}

    public record SubmitDeliverable(
            @NotNull @PositiveOrZero Long lockVersion,
            @NotBlank @Size(max = 512) String title,
            @NotNull @Size(min = 1, max = 20) List<@NotNull UUID> fileIds,
            @NotNull SourceLicense sourceLicense,
            @NotNull @Size(min = 1, max = 10) Map<@NotBlank String, @NotBlank String> evidence,
            @Size(max = 2000) String notes) {}

    public record Review(
            @NotNull @PositiveOrZero Long lockVersion,
            @NotNull Boolean approved,
            @NotBlank @Size(max = 2000) String reason,
            @NotNull @Size(min = 1, max = 10) Map<@NotBlank String, @NotNull ReviewCheck> checks) {}
}
