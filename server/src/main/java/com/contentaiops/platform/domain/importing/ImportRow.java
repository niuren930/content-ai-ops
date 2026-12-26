package com.contentaiops.platform.domain.importing;

import com.contentaiops.platform.domain.upload.ConfirmAction;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 导入行：保存原始行号与列值、文件匹配结果、预览建议和确认后的结果对象。
 *
 * <p>预览阶段结果状态固定为 PENDING；确认时由 {@link #finish} 写入最终结果，行记录只追加确认结果，不原地改写预览依据。
 */
public final class ImportRow {
    private final UUID id;
    private final UUID workspaceId;
    private final UUID importJobId;
    private final int rowNo;
    private final String externalKey;
    private final Map<String, String> rawData;
    private final String title;
    private final String typeCode;
    private final String fileKey;
    private final String scenarioCode;
    private final List<String> tags;
    private final String sourceLabel;
    private final String licenseRef;
    private final String validFromRaw;
    private final String validToRaw;
    private final OffsetDateTime validFrom;
    private final OffsetDateTime validUntil;
    private final UUID uploadJobId;
    private final UUID fileObjectId;
    private final String matchedFileName;
    private final List<ImportCandidate> duplicateCandidates;
    private final List<String> missingFields;
    private final List<String> missingEvidence;
    private final String validationCode;
    private final String validationMessage;
    private final ConfirmAction suggestedAction;
    private final ImportSuggestion suggestedResult;
    private final UUID suggestedAssetId;
    private ConfirmAction chosenAction;
    private UUID targetAssetId;
    private UUID previousVersionId;
    private ImportRowResult resultStatus;
    private String resultCode;
    private String resultMessage;
    private UUID resultAssetId;
    private UUID resultVersionId;
    private UUID resultFileId;
    private final OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;

    /** 仅通过工厂或持久化重建入口创建导入行。 */
    private ImportRow(
            UUID id,
            UUID workspaceId,
            UUID importJobId,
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
            String validFromRaw,
            String validToRaw,
            OffsetDateTime validFrom,
            OffsetDateTime validUntil,
            UUID uploadJobId,
            UUID fileObjectId,
            String matchedFileName,
            List<ImportCandidate> duplicateCandidates,
            List<String> missingFields,
            List<String> missingEvidence,
            String validationCode,
            String validationMessage,
            ConfirmAction suggestedAction,
            ImportSuggestion suggestedResult,
            UUID suggestedAssetId,
            ConfirmAction chosenAction,
            UUID targetAssetId,
            UUID previousVersionId,
            ImportRowResult resultStatus,
            String resultCode,
            String resultMessage,
            UUID resultAssetId,
            UUID resultVersionId,
            UUID resultFileId,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {
        this.id = Objects.requireNonNull(id, "id");
        this.workspaceId = Objects.requireNonNull(workspaceId, "workspaceId");
        this.importJobId = Objects.requireNonNull(importJobId, "importJobId");
        if (rowNo < 1) {
            throw new IllegalArgumentException("导入行号必须大于等于 1");
        }
        this.rowNo = rowNo;
        this.externalKey = text(externalKey);
        this.rawData = immutableMap(rawData);
        this.title = text(title);
        this.typeCode = text(typeCode);
        this.fileKey = text(fileKey);
        this.scenarioCode = text(scenarioCode);
        this.tags = List.copyOf(tags == null ? List.of() : tags);
        this.sourceLabel = text(sourceLabel);
        this.licenseRef = text(licenseRef);
        this.validFromRaw = text(validFromRaw);
        this.validToRaw = text(validToRaw);
        this.validFrom = validFrom;
        this.validUntil = validUntil;
        this.uploadJobId = uploadJobId;
        this.fileObjectId = fileObjectId;
        this.matchedFileName = text(matchedFileName);
        this.duplicateCandidates = List.copyOf(duplicateCandidates == null ? List.of() : duplicateCandidates);
        this.missingFields = List.copyOf(missingFields == null ? List.of() : missingFields);
        this.missingEvidence = List.copyOf(missingEvidence == null ? List.of() : missingEvidence);
        this.validationCode = text(validationCode);
        this.validationMessage = text(validationMessage);
        this.suggestedAction = suggestedAction;
        this.suggestedResult = Objects.requireNonNull(suggestedResult, "suggestedResult");
        this.suggestedAssetId = suggestedAssetId;
        if (suggestedResult != ImportSuggestion.FAILED && suggestedAction == null) {
            throw new IllegalArgumentException("非失败导入行必须记录建议动作");
        }
        this.chosenAction = chosenAction;
        this.targetAssetId = targetAssetId;
        this.previousVersionId = previousVersionId;
        this.resultStatus = Objects.requireNonNull(resultStatus, "resultStatus");
        this.resultCode = text(resultCode);
        this.resultMessage = text(resultMessage);
        this.resultAssetId = resultAssetId;
        this.resultVersionId = resultVersionId;
        this.resultFileId = resultFileId;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
    }

    /** 创建尚未确认的导入预览行。 */
    public static ImportRow preview(
            UUID workspaceId,
            UUID importJobId,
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
            String validFromRaw,
            String validToRaw,
            OffsetDateTime validFrom,
            OffsetDateTime validUntil,
            UUID uploadJobId,
            UUID fileObjectId,
            String matchedFileName,
            List<ImportCandidate> duplicateCandidates,
            List<String> missingFields,
            List<String> missingEvidence,
            String validationCode,
            String validationMessage,
            ConfirmAction suggestedAction,
            ImportSuggestion suggestedResult,
            UUID suggestedAssetId,
            OffsetDateTime now) {
        return new ImportRow(
                UUID.randomUUID(),
                workspaceId,
                importJobId,
                rowNo,
                externalKey,
                rawData,
                title,
                typeCode,
                fileKey,
                scenarioCode,
                tags,
                sourceLabel,
                licenseRef,
                validFromRaw,
                validToRaw,
                validFrom,
                validUntil,
                uploadJobId,
                fileObjectId,
                matchedFileName,
                duplicateCandidates,
                missingFields,
                missingEvidence,
                validationCode,
                validationMessage,
                suggestedAction,
                suggestedResult,
                suggestedAssetId,
                null,
                null,
                null,
                ImportRowResult.PENDING,
                "",
                "",
                null,
                null,
                null,
                now,
                now);
    }

    /** 从持久化数据重建导入行。 */
    public static ImportRow reconstitute(
            UUID id,
            UUID workspaceId,
            UUID importJobId,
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
            String validFromRaw,
            String validToRaw,
            OffsetDateTime validFrom,
            OffsetDateTime validUntil,
            UUID uploadJobId,
            UUID fileObjectId,
            String matchedFileName,
            List<ImportCandidate> duplicateCandidates,
            List<String> missingFields,
            List<String> missingEvidence,
            String validationCode,
            String validationMessage,
            ConfirmAction suggestedAction,
            ImportSuggestion suggestedResult,
            UUID suggestedAssetId,
            ConfirmAction chosenAction,
            UUID targetAssetId,
            UUID previousVersionId,
            ImportRowResult resultStatus,
            String resultCode,
            String resultMessage,
            UUID resultAssetId,
            UUID resultVersionId,
            UUID resultFileId,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {
        return new ImportRow(
                id,
                workspaceId,
                importJobId,
                rowNo,
                externalKey,
                rawData,
                title,
                typeCode,
                fileKey,
                scenarioCode,
                tags,
                sourceLabel,
                licenseRef,
                validFromRaw,
                validToRaw,
                validFrom,
                validUntil,
                uploadJobId,
                fileObjectId,
                matchedFileName,
                duplicateCandidates,
                missingFields,
                missingEvidence,
                validationCode,
                validationMessage,
                suggestedAction,
                suggestedResult,
                suggestedAssetId,
                chosenAction,
                targetAssetId,
                previousVersionId,
                resultStatus,
                resultCode,
                resultMessage,
                resultAssetId,
                resultVersionId,
                resultFileId,
                createdAt,
                updatedAt);
    }

    /** 写入确认动作、目标对象和逐行结果；仅允许从 PENDING 推进一次。 */
    public void finish(
            ConfirmAction chosenAction,
            UUID targetAssetId,
            UUID previousVersionId,
            ImportRowResult resultStatus,
            String resultCode,
            String resultMessage,
            UUID resultAssetId,
            UUID resultVersionId,
            UUID resultFileId,
            OffsetDateTime now) {
        if (this.resultStatus != ImportRowResult.PENDING) {
            throw new ImportJobStateException("导入行已确认，不能重复写入结果");
        }
        if (resultStatus == null || resultStatus == ImportRowResult.PENDING) {
            throw new IllegalArgumentException("确认结果状态不能为空或保持待确认");
        }
        this.chosenAction = chosenAction;
        this.targetAssetId = targetAssetId;
        this.previousVersionId = previousVersionId;
        this.resultStatus = resultStatus;
        this.resultCode = text(resultCode);
        this.resultMessage = text(resultMessage);
        this.resultAssetId = resultAssetId;
        this.resultVersionId = resultVersionId;
        this.resultFileId = resultFileId;
        this.updatedAt = Objects.requireNonNull(now, "now");
    }

    /** 规范化文本字段，空值转为空字符串。 */
    private static String text(String value) {
        return value == null ? "" : value.trim();
    }

    /** 复制原始行数据为不可变映射。 */
    private static Map<String, String> immutableMap(Map<String, String> value) {
        if (value == null || value.isEmpty()) {
            return Map.of();
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>(value));
    }

    /** 返回导入行 ID。 */
    public UUID id() {
        return id;
    }

    /** 返回所属工作空间 ID。 */
    public UUID workspaceId() {
        return workspaceId;
    }

    /** 返回所属导入任务 ID。 */
    public UUID importJobId() {
        return importJobId;
    }

    /** 返回 CSV 原始物理行号。 */
    public int rowNo() {
        return rowNo;
    }

    /** 返回外部业务行键。 */
    public String externalKey() {
        return externalKey;
    }

    /** 返回原始行数据。 */
    public Map<String, String> rawData() {
        return rawData;
    }

    /** 返回解析后的标题。 */
    public String title() {
        return title;
    }

    /** 返回解析后的资料类型编码。 */
    public String typeCode() {
        return typeCode;
    }

    /** 返回解析后的文件键。 */
    public String fileKey() {
        return fileKey;
    }

    /** 返回解析后的场景编码。 */
    public String scenarioCode() {
        return scenarioCode;
    }

    /** 返回解析后的标签列表。 */
    public List<String> tags() {
        return tags;
    }

    /** 返回来源标签。 */
    public String sourceLabel() {
        return sourceLabel;
    }

    /** 返回许可引用编号。 */
    public String licenseRef() {
        return licenseRef;
    }

    /** 返回原始开始日期文本。 */
    public String validFromRaw() {
        return validFromRaw;
    }

    /** 返回原始结束日期文本。 */
    public String validToRaw() {
        return validToRaw;
    }

    /** 返回按空间时区解析的许可生效时间。 */
    public OffsetDateTime validFrom() {
        return validFrom;
    }

    /** 返回按空间时区解析的许可结束上限。 */
    public OffsetDateTime validUntil() {
        return validUntil;
    }

    /** 返回匹配的上传任务 ID。 */
    public UUID uploadJobId() {
        return uploadJobId;
    }

    /** 返回匹配的文件对象 ID。 */
    public UUID fileObjectId() {
        return fileObjectId;
    }

    /** 返回匹配的上传任务文件名快照。 */
    public String matchedFileName() {
        return matchedFileName;
    }

    /** 返回重复候选资产列表。 */
    public List<ImportCandidate> duplicateCandidates() {
        return duplicateCandidates;
    }

    /** 返回缺少的必填字段列表。 */
    public List<String> missingFields() {
        return missingFields;
    }

    /** 返回缺少的来源或许可证据字段列表。 */
    public List<String> missingEvidence() {
        return missingEvidence;
    }

    /** 返回预览校验失败代码。 */
    public String validationCode() {
        return validationCode;
    }

    /** 返回预览校验失败说明。 */
    public String validationMessage() {
        return validationMessage;
    }

    /** 返回预览建议动作。 */
    public ConfirmAction suggestedAction() {
        return suggestedAction;
    }

    /** 返回预览建议结果。 */
    public ImportSuggestion suggestedResult() {
        return suggestedResult;
    }

    /** 返回预览建议目标资产 ID。 */
    public UUID suggestedAssetId() {
        return suggestedAssetId;
    }

    /** 返回确认采用的动作。 */
    public ConfirmAction chosenAction() {
        return chosenAction;
    }

    /** 返回确认时采用的目标资产 ID。 */
    public UUID targetAssetId() {
        return targetAssetId;
    }

    /** 返回确认时指定的前序版本 ID。 */
    public UUID previousVersionId() {
        return previousVersionId;
    }

    /** 返回确认结果状态。 */
    public ImportRowResult resultStatus() {
        return resultStatus;
    }

    /** 返回确认结果代码。 */
    public String resultCode() {
        return resultCode;
    }

    /** 返回确认结果说明。 */
    public String resultMessage() {
        return resultMessage;
    }

    /** 返回确认后的资产 ID。 */
    public UUID resultAssetId() {
        return resultAssetId;
    }

    /** 返回确认后的版本 ID。 */
    public UUID resultVersionId() {
        return resultVersionId;
    }

    /** 返回确认后的文件对象 ID。 */
    public UUID resultFileId() {
        return resultFileId;
    }

    /** 返回创建时间。 */
    public OffsetDateTime createdAt() {
        return createdAt;
    }

    /** 返回最近更新时间。 */
    public OffsetDateTime updatedAt() {
        return updatedAt;
    }
}
