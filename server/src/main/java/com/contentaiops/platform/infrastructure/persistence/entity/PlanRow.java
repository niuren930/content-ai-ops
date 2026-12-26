package com.contentaiops.platform.infrastructure.persistence.entity;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 内容准备计划持久化行。 */
public class PlanRow {
    public UUID id;
    public UUID workspaceId;
    public String title;
    public String purpose;
    public String audience;
    public String channel;
    public String region;
    public String timezone;
    public OffsetDateTime useFrom;
    public OffsetDateTime useUntil;
    public OffsetDateTime preparationDeadline;
    public UUID ownerId;
    public String status;
    public int revisionNo;
    public UUID requestKey;
    public UUID createdBy;
    public OffsetDateTime createdAt;
    public UUID updatedBy;
    public OffsetDateTime updatedAt;
    public long lockVersion;
}
