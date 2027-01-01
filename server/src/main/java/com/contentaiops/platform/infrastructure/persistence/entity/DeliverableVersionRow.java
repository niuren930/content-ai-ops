package com.contentaiops.platform.infrastructure.persistence.entity;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 不可变制作稿件持久化行。 */
public class DeliverableVersionRow {
    public UUID id;
    public UUID workspaceId;
    public UUID workOrderId;
    public int submissionNumber;
    public UUID requestKey;
    public String title;
    public String fileIds;
    public String fileDigests;
    public String sourceLicense;
    public String evidence;
    /** 按稿件标识关联的行业字段，历史稿件为空。 */
    public String businessFields;

    public String notes;
    public String status;
    public UUID submittedBy;
    public OffsetDateTime submittedAt;
    public long lockVersion;
}
