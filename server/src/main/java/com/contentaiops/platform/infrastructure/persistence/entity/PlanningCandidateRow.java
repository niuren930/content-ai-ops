package com.contentaiops.platform.infrastructure.persistence.entity;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 覆盖候选查询投影。 */
public class PlanningCandidateRow {
    public UUID assetId;
    public String assetTitle;
    public String assetStatus;
    public UUID versionId;
    public boolean currentVersion;
    public String versionStatus;
    public String licenseStatus;
    public String content;
    /** 正式版本入库时批准的使用范围。 */
    public String publication;

    public String logicalDigest;
    public boolean filesSafe;
    public OffsetDateTime versionCreatedAt;
}
