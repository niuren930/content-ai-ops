package com.contentaiops.platform.infrastructure.persistence.entity;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 不可变需求修订持久化行。 */
public class RequirementRevisionRow {
    /** 需求修订关联的类型配置 JSON，未登记规则时为空。 */
    public String typeRule;
    /** 冻结的字段条件 JSON，历史空值按空对象读取。 */
    public String matchFields;
    /** 独占分配标志，旧需求可复用。 */
    public boolean exclusive;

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
