package com.contentaiops.platform.infrastructure.persistence.entity;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 内部持久化投影，JSON 字符串只在适配器内编码。 */
public class AssetVersionRow {
    public UUID id;
    public UUID workspaceId;
    public UUID assetId;
    public int versionNumber;
    public UUID previousVersionId;
    public UUID requestKey;
    public String content;
    public UUID createdBy;
    public OffsetDateTime createdAt;
    public String status;
    public String licenseStatus;
    public UUID reviewerId;
    public String reviewComment;
    public String publication;
    public long lockVersion;
}
