package com.contentaiops.platform.infrastructure.persistence.entity;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 计划需求稳定身份持久化行。 */
public class RequirementRow {
    public UUID id;
    public UUID workspaceId;
    public UUID planId;
    public String stableKey;
    public int currentRevisionNo;
    public String status;
    public UUID createdBy;
    public OffsetDateTime createdAt;
    public UUID updatedBy;
    public OffsetDateTime updatedAt;
    public long lockVersion;
}
