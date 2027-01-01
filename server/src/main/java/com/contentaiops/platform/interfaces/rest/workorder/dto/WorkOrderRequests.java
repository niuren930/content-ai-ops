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
    /** 工具类私有构造器，禁止实例化。 */
    private WorkOrderRequests() {}

    /** 从缺口创建制作单。 */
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

    /** 调整制作单制作人、审核人和交付截止时间。 */
    public record Assign(
            @NotNull @PositiveOrZero Long lockVersion,
            UUID assigneeId,
            @NotNull UUID reviewerId,
            @NotNull OffsetDateTime dueAt) {}

    /** 使用乐观锁执行状态动作。 */
    public record LockVersion(@NotNull @PositiveOrZero Long lockVersion) {}

    /** 携带乐观锁版本与原因说明的拒绝或取消请求。 */
    public record Reason(@NotNull @PositiveOrZero Long lockVersion, @NotBlank @Size(max = 1000) String reason) {}

    /** 提交不可变稿件版本。 */
    public record SubmitDeliverable(
            @NotNull @PositiveOrZero Long lockVersion,
            @NotBlank @Size(max = 512) String title,
            @NotNull @Size(min = 1, max = 20) List<@NotNull UUID> fileIds,
            @NotNull SourceLicense sourceLicense,
            @NotNull @Size(min = 1, max = 10) Map<@NotBlank String, @NotBlank String> evidence,
            @Size(max = 2000) String notes,
            /** 行业制作人补充的字段，不能更改冻结条件。 */
            @Size(max = 20) Map<String, String> businessFields) {}

    /** 审核稿件并记录逐项检查结果。 */
    public record Review(
            @NotNull @PositiveOrZero Long lockVersion,
            @NotNull Boolean approved,
            @NotBlank @Size(max = 2000) String reason,
            @NotNull @Size(min = 1, max = 10) Map<@NotBlank String, @NotNull ReviewCheck> checks) {}
}
