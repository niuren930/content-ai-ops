package com.contentaiops.platform.domain.planning;

import com.contentaiops.platform.domain.asset.AssetStatus;
import com.contentaiops.platform.domain.asset.LicenseStatus;
import com.contentaiops.platform.domain.asset.VersionContent;
import com.contentaiops.platform.domain.asset.VersionStatus;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

/** 覆盖候选：每个资产取当前正式版本；无正式指针时取最新版本仅用于解释排除原因。 */
public record CoverageCandidate(
        UUID assetId,
        String assetTitle,
        AssetStatus assetStatus,
        UUID versionId,
        boolean currentVersion,
        VersionStatus versionStatus,
        LicenseStatus licenseStatus,
        VersionContent content,
        String logicalDigest,
        boolean filesSafe,
        OffsetDateTime versionCreatedAt) {

    /** 校验候选必填字段：资产与版本标识、版本状态、许可状态及版本内容不能为空。 */
    public CoverageCandidate {
        Objects.requireNonNull(assetId, "assetId");
        Objects.requireNonNull(versionId, "versionId");
        Objects.requireNonNull(versionStatus, "versionStatus");
        Objects.requireNonNull(licenseStatus, "licenseStatus");
        Objects.requireNonNull(content, "content");
    }
}
