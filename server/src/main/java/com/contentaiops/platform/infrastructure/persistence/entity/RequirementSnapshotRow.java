package com.contentaiops.platform.infrastructure.persistence.entity;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 需求稳定身份与当前不可变修订的联合查询投影。 */
public class RequirementSnapshotRow {
    public UUID id;
    public UUID workspaceId;
    public UUID planId;
    public String stableKey;
    public int currentRevisionNo;
    public String status;
    public UUID requirementCreatedBy;
    public OffsetDateTime requirementCreatedAt;
    public UUID requirementUpdatedBy;
    public OffsetDateTime requirementUpdatedAt;
    public long lockVersion;
    public UUID revisionId;
    public int revisionNo;
    public String revisionTitle;
    public String revisionTypeCode;
    public int revisionQuantity;
    public boolean revisionRequired;
    public OffsetDateTime revisionDeadlineAt;
    public String revisionAcceptanceItems;
    public String revisionChangeReason;
    public UUID revisionCreatedBy;
    public OffsetDateTime revisionCreatedAt;
}
