package com.contentaiops.platform.infrastructure.persistence.entity;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 不可变需求修订持久化行。 */
public class RequirementRevisionRow {
    public UUID id;
    public UUID workspaceId;
    public UUID requirementId;
    public int revisionNo;
    public String title;
    public String typeCode;
    public int quantity;
    public boolean required;
    public OffsetDateTime deadlineAt;
    public String acceptanceItems;
    public String changeReason;
    public UUID createdBy;
    public OffsetDateTime createdAt;
}
