package com.contentaiops.platform.domain.planning;

/** 覆盖批次汇总；ready 表示已有当前有效渠道回执的内容，未回执合格内容计入待上架。 */
public record CoverageSummary(
        int requirementCount,
        int requiredRequirementCount,
        int requiredQuantity,
        int eligibleQuantity,
        int readyQuantity,
        int missingQuantity,
        int pendingListingQuantity,
        boolean fullyCovered,
        String emptyReason) {

    /** 构造空汇总：所有数量为零、未完全覆盖，并记录空结果原因码。 */
    public static CoverageSummary empty(String reason) {
        return new CoverageSummary(0, 0, 0, 0, 0, 0, 0, false, reason);
    }
}
