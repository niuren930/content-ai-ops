package com.contentaiops.platform.domain.planning;

/** 覆盖批次汇总；渠道就绪尚未接入时 ready 仅表示内容就绪。 */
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
