package com.contentaiops.platform.interfaces.rest.asset.dto;

import com.contentaiops.platform.domain.asset.*;
import java.time.OffsetDateTime;
import java.util.UUID;

public record AssetVersionResponse(
        UUID id,
        UUID workspaceId,
        UUID assetId,
        int number,
        UUID previousVersionId,
        VersionContent content,
        UUID createdBy,
        OffsetDateTime createdAt,
        VersionStatus status,
        LicenseStatus licenseStatus,
        UUID reviewerId,
        String reviewComment,
        PublicationScope publication,
        long lockVersion) {
    public static AssetVersionResponse from(AssetVersion v) {
        return new AssetVersionResponse(
                v.id(),
                v.workspaceId(),
                v.assetId(),
                v.number(),
                v.previousVersionId(),
                v.content(),
                v.createdBy(),
                v.createdAt(),
                v.status(),
                v.licenseStatus(),
                v.reviewerId(),
                v.reviewComment(),
                v.publication(),
                v.lockVersion());
    }
}
