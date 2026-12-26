package com.contentaiops.platform.interfaces.rest.asset.dto;

import com.contentaiops.platform.domain.asset.LicenseStatus;
import com.contentaiops.platform.domain.asset.PublicationScope;
import com.contentaiops.platform.domain.asset.VersionContent;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.UUID;

/** 资产版本创建与版本状态流转请求 DTO。 */
public final class VersionRequests {
    /** 工具类不允许实例化。 */
    private VersionRequests() {}

    /** 创建版本请求：可指定前置版本并提交版本内容与文件引用。 */
    public record Create(UUID previousVersionId, @NotNull @Valid VersionContent content) {}

    /** 送审请求：携带并发版本号与指定审核人。 */
    public record Submit(@NotNull @PositiveOrZero Long lockVersion, @NotNull UUID reviewerId) {}

    /** 审核请求：携带并发版本号、是否通过、原因及检查项结果。 */
    public record Review(
            @NotNull @PositiveOrZero Long lockVersion,
            @NotNull Boolean approved,
            @NotBlank @Size(max = 1000) String reason,
            @NotNull @Size(max = 10) java.util.Map<@NotBlank String, @NotNull Boolean> checks) {}

    /** 许可核验请求：携带并发版本号、许可结论与原因。 */
    public record VerifyLicense(
            @NotNull @PositiveOrZero Long lockVersion,
            @NotNull LicenseStatus decision,
            @NotBlank @Size(max = 1000) String reason) {}

    /** 发布请求：携带并发版本号与发布范围。 */
    public record Publish(@NotNull @PositiveOrZero Long lockVersion, @NotNull @Valid PublicationScope scope) {}

    /** 撤回或修订请求：携带并发版本号与必填原因。 */
    public record Revision(@NotNull @PositiveOrZero Long lockVersion, @NotBlank @Size(max = 1000) String reason) {}
}
