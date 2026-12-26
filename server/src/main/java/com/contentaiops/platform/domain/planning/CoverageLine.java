package com.contentaiops.platform.domain.planning;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** 一次覆盖批次中的需求结果行。 */
public record CoverageLine(
        UUID id,
        UUID workspaceId,
        UUID runId,
        UUID requirementId,
        UUID requirementRevisionId,
        String stableKey,
        String title,
        String typeCode,
        boolean required,
        OffsetDateTime deadlineAt,
        int requiredQuantity,
        int eligibleQuantity,
        int readyQuantity,
        int missingQuantity,
        int pendingListingQuantity,
        List<CoverageExclusion> exclusions,
        List<UUID> selectedVersionIds,
        List<UUID> selectedAssetIds) {

    public CoverageLine {
        exclusions = exclusions == null ? List.of() : List.copyOf(exclusions);
        selectedVersionIds = selectedVersionIds == null ? List.of() : List.copyOf(selectedVersionIds);
        selectedAssetIds = selectedAssetIds == null ? List.of() : List.copyOf(selectedAssetIds);
    }
}
