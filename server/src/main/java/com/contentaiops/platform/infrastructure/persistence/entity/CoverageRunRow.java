package com.contentaiops.platform.infrastructure.persistence.entity;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 覆盖计算批次持久化行。 */
public class CoverageRunRow {
    public UUID id;
    public UUID workspaceId;
    public UUID planId;
    public int planRevisionNo;
    public int runNumber;
    public String rulesVersion;
    public OffsetDateTime asOf;
    public String inputWatermark;
    public String channelReadinessStatus;
    public String summary;
    public String planSnapshot;
    public UUID requestKey;
    public String status;
    public UUID createdBy;
    public OffsetDateTime createdAt;
}
