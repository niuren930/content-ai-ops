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

    public static CoverageSummary empty(String reason) {
        return new CoverageSummary(0, 0, 0, 0, 0, 0, 0, false, reason);
    }
}
