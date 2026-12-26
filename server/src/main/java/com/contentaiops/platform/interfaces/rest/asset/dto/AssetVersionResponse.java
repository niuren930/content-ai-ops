package com.contentaiops.platform.interfaces.rest.asset.dto;

import com.contentaiops.platform.domain.asset.*;
import java.time.OffsetDateTime;
import java.util.UUID;

/** 资产版本响应 DTO，包含版本内容、审核状态、许可状态、发布范围与并发版本号。 */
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
    /** 将领域资产版本转换为 REST 响应 DTO。 */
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
