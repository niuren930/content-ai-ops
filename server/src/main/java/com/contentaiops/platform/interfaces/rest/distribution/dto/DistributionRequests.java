package com.contentaiops.platform.interfaces.rest.distribution.dto;

import com.contentaiops.platform.domain.distribution.ReceiptStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** 发布清单、回执、领取和外部副本处置请求。 */
public final class DistributionRequests {
    /** 私有构造器，禁止实例化该请求 DTO 容器类。 */
    private DistributionRequests() {}

    public record Item(@NotNull UUID assetId, @NotNull UUID versionId) {}

    public record Create(
            @NotNull UUID planId,
            @NotBlank @Size(max = 512) String title,
            @NotEmpty @Size(max = 100) List<@Valid Item> items,
            @NotNull OffsetDateTime openFrom,
            @NotNull OffsetDateTime openUntil,
            @Size(max = 64) String timezone,
            @Size(max = 2000) String note) {}

    public record Revise(
            @NotNull @PositiveOrZero Long lockVersion,
            @NotBlank @Size(max = 512) String title,
            @NotEmpty @Size(max = 100) List<@Valid Item> items,
            @NotNull OffsetDateTime openFrom,
            @NotNull OffsetDateTime openUntil,
            @Size(max = 64) String timezone,
            @Size(max = 2000) String note) {}

    public record LockVersion(@NotNull @PositiveOrZero Long lockVersion) {}

    public record Receipt(
            @NotNull UUID releaseItemId,
            @NotBlank @Size(max = 512) String targetIdentity,
            @Size(max = 2000) String entryUrl,
            @NotBlank @Size(max = 2000) String evidence,
            @NotNull @Pattern(regexp = "VERIFIED|REJECTED") String status,
            @Size(max = 2000) String note) {
        /**
         * 将请求中的状态字符串转换为渠道回执状态枚举，取值已由校验注解限制为 VERIFIED 或 REJECTED。
         *
         * @return 渠道回执状态枚举
         */
        public ReceiptStatus receiptStatus() {
            return ReceiptStatus.valueOf(status);
        }
    }

    public record Invalidate(@NotNull @PositiveOrZero Long lockVersion, @NotBlank @Size(max = 1000) String reason) {}

    public record ResolveDisposition(
            @NotNull @PositiveOrZero Long lockVersion, @NotBlank @Size(max = 2000) String note) {}

    public record ConfirmUse(@Size(max = 1000) String note) {}
}
