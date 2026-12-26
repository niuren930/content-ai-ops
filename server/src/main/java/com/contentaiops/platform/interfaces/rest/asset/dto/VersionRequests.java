package com.contentaiops.platform.interfaces.rest.asset.dto;

import com.contentaiops.platform.domain.asset.LicenseStatus;
import com.contentaiops.platform.domain.asset.PublicationScope;
import com.contentaiops.platform.domain.asset.VersionContent;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.UUID;

public final class VersionRequests {
    private VersionRequests() {}

    public record Create(UUID previousVersionId, @NotNull @Valid VersionContent content) {}

    public record Submit(@NotNull @PositiveOrZero Long lockVersion, @NotNull UUID reviewerId) {}

    public record Review(
            @NotNull @PositiveOrZero Long lockVersion,
            @NotNull Boolean approved,
            @NotBlank @Size(max = 1000) String reason,
            @NotNull @Size(max = 10) java.util.Map<@NotBlank String, @NotNull Boolean> checks) {}

    public record VerifyLicense(
            @NotNull @PositiveOrZero Long lockVersion,
            @NotNull LicenseStatus decision,
            @NotBlank @Size(max = 1000) String reason) {}

    public record Publish(@NotNull @PositiveOrZero Long lockVersion, @NotNull @Valid PublicationScope scope) {}

    public record Revision(@NotNull @PositiveOrZero Long lockVersion, @NotBlank @Size(max = 1000) String reason) {}
}
