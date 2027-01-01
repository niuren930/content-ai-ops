package com.contentaiops.platform.infrastructure.persistence.entity;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 制作单持久化行。 */
public class WorkOrderRow {
    /** 需求修订关联的类型配置 JSON，未登记规则时为空。 */
    public String typeRule;

    public UUID id;
    public UUID workspaceId;
    public UUID planId;
    public UUID requirementId;
    public UUID requirementRevisionId;
    public UUID coverageRunId;
    public UUID gapId;
    public UUID requestKey;
    public String path;
    public String title;
    public String typeCode;
    /** 从不可变需求修订读取的字段快照 JSON，无规则时为空。 */
    public String businessFields;

    public String formatSpec;
    public int quantity;
    public String purpose;
    public String audience;
    public String channel;
    public String region;
    public OffsetDateTime useFrom;
    public OffsetDateTime useUntil;
    public UUID assigneeId;
    public UUID reviewerId;
    public OffsetDateTime dueAt;
    public OffsetDateTime requirementDeadlineAt;
    public String acceptanceItems;
    public UUID stagingAssetId;
    public UUID targetAssetId;
    public String status;
    public UUID currentDeliverableId;
    public UUID approvedDeliverableId;
    public UUID publishedVersionId;
    public String rejectedReason;
    public String cancelReason;
    public OffsetDateTime acceptedAt;
    public OffsetDateTime submittedAt;
    public OffsetDateTime approvedAt;
    public OffsetDateTime publishedAt;
    public UUID createdBy;
    public OffsetDateTime createdAt;
    public UUID updatedBy;
    public OffsetDateTime updatedAt;
    public long lockVersion;
}
