package com.contentaiops.platform.infrastructure.persistence.entity;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 覆盖需求结果行持久化投影。 */
public class CoverageLineRow {
    public UUID id;
    public UUID workspaceId;
    public UUID runId;
    public UUID requirementId;
    public UUID requirementRevisionId;
    public String stableKey;
    public String title;
    public String typeCode;
    public boolean requiredItem;
    public OffsetDateTime deadlineAt;
    public int requiredQuantity;
    public int eligibleQuantity;
    public int readyQuantity;
    public int missingQuantity;
    public int pendingListingQuantity;
    public String exclusions;
    public String selectedVersionIds;
    public String selectedAssetIds;
}
