package com.contentaiops.platform.interfaces.rest.importing.dto;

import com.contentaiops.platform.domain.importing.ImportRow;
import com.contentaiops.platform.domain.importing.ImportRowResult;
import com.contentaiops.platform.domain.upload.ConfirmAction;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 导入行响应：原始数据、文件匹配、缺失项、建议结果、重复候选、计划写入对象与确认结果。 */
public record ImportRowResponse(
        UUID id,
        int rowNo,
        String externalKey,
        Map<String, String> rawData,
        String title,
        String typeCode,
        String fileKey,
        String scenarioCode,
        List<String> tags,
        String sourceLabel,
        String licenseRef,
        String validFrom,
        String validTo,
        OffsetDateTime validFromAt,
        OffsetDateTime validUntilAt,
        boolean fileMatched,
        UUID uploadJobId,
        UUID fileId,
        String matchedFileName,
        List<ImportDuplicateCandidateResponse> duplicateCandidates,
        List<String> missingFields,
        List<String> missingEvidence,
        String validationCode,
        String validationMessage,
        String suggestedAction,
        String suggestedResult,
        UUID suggestedAssetId,
        List<String> plannedWrites,
        String chosenAction,
        UUID targetAssetId,
        UUID previousVersionId,
        String resultStatus,
        String resultCode,
        String resultMessage,
        UUID resultAssetId,
        UUID resultVersionId,
        UUID resultFileId,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
    /** 将领域导入行转换为接口响应。 */
    public static ImportRowResponse from(ImportRow row) {
        return new ImportRowResponse(
                row.id(),
                row.rowNo(),
                row.externalKey(),
                row.rawData(),
                row.title(),
                row.typeCode(),
                row.fileKey(),
                row.scenarioCode(),
                row.tags(),
                row.sourceLabel(),
                row.licenseRef(),
                row.validFromRaw(),
                row.validToRaw(),
                row.validFrom(),
                row.validUntil(),
                row.uploadJobId() != null && row.fileObjectId() != null,
                row.uploadJobId(),
                row.fileObjectId(),
                row.matchedFileName(),
                row.duplicateCandidates().stream()
                        .map(ImportDuplicateCandidateResponse::from)
                        .toList(),
                row.missingFields(),
                row.missingEvidence(),
                row.validationCode(),
                row.validationMessage(),
                row.suggestedAction() == null ? null : row.suggestedAction().name(),
                row.suggestedResult().name(),
                row.suggestedAssetId(),
                plannedWrites(row),
                row.chosenAction() == null ? null : row.chosenAction().name(),
                row.targetAssetId(),
                row.previousVersionId(),
                row.resultStatus().name(),
                row.resultCode(),
                row.resultMessage(),
                row.resultAssetId(),
                row.resultVersionId(),
                row.resultFileId(),
                row.createdAt(),
                row.updatedAt());
    }

    /** 计算确认后计划写入或已经写入的对象类型，供预览展示；失败和跳过行不写对象。 */
    private static List<String> plannedWrites(ImportRow row) {
        if (row.resultStatus() == ImportRowResult.FAILED || row.resultStatus() == ImportRowResult.SKIPPED) {
            return List.of();
        }
        ConfirmAction action = row.resultStatus() == ImportRowResult.PENDING
                ? (row.suggestedResult() == com.contentaiops.platform.domain.importing.ImportSuggestion.FAILED
                        ? null
                        : row.suggestedAction())
                : row.chosenAction();
        if (action == null) {
            return List.of();
        }
        List<String> writes = new ArrayList<>();
        switch (action) {
            case CREATE_ASSET -> {
                writes.add("ASSET");
                writes.add("ASSET_VERSION");
                writes.add("FILE_LINK");
            }
            case APPEND_VERSION -> {
                writes.add("ASSET_VERSION");
                writes.add("FILE_LINK");
            }
            case LINK_EXISTING -> writes.add("FILE_LINK");
            case SKIP -> {
                // 跳过不写对象。
            }
        }
        return List.copyOf(writes);
    }
}
