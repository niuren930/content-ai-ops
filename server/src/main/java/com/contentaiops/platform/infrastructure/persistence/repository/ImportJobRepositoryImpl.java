package com.contentaiops.platform.infrastructure.persistence.repository;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.port.out.importing.ImportJobRepository;
import com.contentaiops.platform.domain.importing.ImportCandidate;
import com.contentaiops.platform.domain.importing.ImportJob;
import com.contentaiops.platform.domain.importing.ImportJobStatus;
import com.contentaiops.platform.domain.importing.ImportRow;
import com.contentaiops.platform.domain.importing.ImportRowResult;
import com.contentaiops.platform.domain.importing.ImportSuggestion;
import com.contentaiops.platform.domain.importing.ImportSummary;
import com.contentaiops.platform.domain.upload.ConfirmAction;
import com.contentaiops.platform.infrastructure.mapper.ImportJobMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.ImportJobRow;
import com.contentaiops.platform.infrastructure.persistence.entity.ImportRowRow;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

/** CSV 导入任务与导入行持久化适配器，JSONB 列由 Jackson 转为领域对象，所有读写限定工作空间。 */
@Repository
public class ImportJobRepositoryImpl implements ImportJobRepository {
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {};
    private static final TypeReference<LinkedHashMap<String, String>> STRING_MAP = new TypeReference<>() {};
    private static final TypeReference<List<ImportCandidate>> CANDIDATE_LIST = new TypeReference<>() {};

    /** 每行预览绑定 39 个值。限制单条语句的绑定参数数量和临时对象，批次始终共用调用方事务。 */
    private static final int ROW_BATCH_SIZE = 100;

    private final ImportJobMapper mapper;
    private final ObjectMapper json;

    /** 创建导入持久化适配器并注入 Mapper 与 JSON 序列化器。 */
    public ImportJobRepositoryImpl(ImportJobMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    /** 创建导入任务。 */
    @Override
    public ImportJob create(ImportJob job) {
        mapper.insertJob(toRow(job));
        return job;
    }

    /** 批量写入导入预览行。 */
    @Override
    public void createRows(List<ImportRow> rows) {
        for (int i = 0; i < rows.size(); i += ROW_BATCH_SIZE) {
            var batch = rows.subList(i, Math.min(i + ROW_BATCH_SIZE, rows.size())).stream()
                    .map(this::toRow)
                    .toList();
            if (mapper.insertRows(batch) != batch.size()) {
                throw new ApplicationExceptions.Conflict(ErrorMessages.IMPORT_JOB_UPDATE_CONFLICT);
            }
        }
    }

    /** 按工作空间与任务 ID 查询。 */
    @Override
    public Optional<ImportJob> findById(UUID workspaceId, UUID importJobId) {
        return Optional.ofNullable(mapper.findJob(workspaceId, importJobId)).map(this::toDomain);
    }

    /** 按工作空间与任务 ID 查询并锁定任务行。 */
    @Override
    public Optional<ImportJob> lockById(UUID workspaceId, UUID importJobId) {
        return Optional.ofNullable(mapper.lockJob(workspaceId, importJobId)).map(this::toDomain);
    }

    /** 按筛选条件分页查询导入任务。 */
    @Override
    public List<ImportJob> list(
            UUID workspaceId, UUID createdBy, UUID batchId, ImportJobStatus status, long offset, int limit) {
        return mapper
                .listJobs(workspaceId, createdBy, batchId, status == null ? null : status.name(), offset, limit)
                .stream()
                .map(this::toDomain)
                .toList();
    }

    /** 按原始行号顺序查询逐行记录。 */
    @Override
    public List<ImportRow> findRows(UUID workspaceId, UUID importJobId) {
        return mapper.findRows(workspaceId, importJobId).stream()
                .map(this::toDomain)
                .toList();
    }

    /** 使用乐观锁更新导入任务；并发冲突时抛出业务冲突。 */
    @Override
    public void update(ImportJob job) {
        if (mapper.updateJob(toRow(job)) != 1) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.IMPORT_JOB_UPDATE_CONFLICT);
        }
    }

    /** 更新逐行确认结果；行已被其他请求改动时抛出业务冲突。 */
    @Override
    public void updateRows(List<ImportRow> rows) {
        // 任一行乐观锁更新失败时抛出并发冲突
        for (ImportRow row : rows) {
            if (mapper.updateRow(toResult(row)) != 1) {
                throw new ApplicationExceptions.Conflict(ErrorMessages.IMPORT_JOB_UPDATE_CONFLICT);
            }
        }
    }

    /** 将领域任务转换为持久化行。 */
    private ImportJobRow toRow(ImportJob job) {
        ImportJobRow row = new ImportJobRow();
        row.id = job.id();
        row.workspaceId = job.workspaceId();
        row.batchId = job.batchId();
        row.status = job.status().name();
        row.originalName = job.originalName();
        row.sourceSizeBytes = job.sourceSizeBytes();
        row.sourceSha256 = job.sourceSha256();
        row.headersJson = writeJson(job.headers());
        row.mappingJson = writeJson(job.mapping());
        row.totalRows = job.totalRows();
        ImportSummary summary = job.summary();
        row.createdCount = summary.created();
        row.appendedCount = summary.appended();
        row.linkedCount = summary.linked();
        row.skippedCount = summary.skipped();
        row.pendingEvidenceCount = summary.pendingEvidence();
        row.failedCount = summary.failed();
        row.createdBy = job.createdBy();
        row.createdAt = job.createdAt();
        row.confirmedBy = job.confirmedBy();
        row.confirmedAt = job.confirmedAt();
        row.updatedAt = job.updatedAt();
        row.lockVersion = job.lockVersion();
        return row;
    }

    /** 将领域导入行转换为持久化行，空枚举用空字符串表示未设置。 */
    private ImportRowRow toRow(ImportRow row) {
        ImportRowRow entity = toResult(row);
        entity.rowNo = row.rowNo();
        entity.externalKey = row.externalKey();
        entity.rawDataJson = writeJson(row.rawData());
        entity.title = row.title();
        entity.typeCode = row.typeCode();
        entity.fileKey = row.fileKey();
        entity.scenarioCode = row.scenarioCode();
        entity.tagsJson = writeJson(row.tags());
        entity.sourceLabel = row.sourceLabel();
        entity.licenseRef = row.licenseRef();
        entity.validFromRaw = row.validFromRaw();
        entity.validToRaw = row.validToRaw();
        entity.validFrom = row.validFrom();
        entity.validUntil = row.validUntil();
        entity.uploadJobId = row.uploadJobId();
        entity.fileObjectId = row.fileObjectId();
        entity.matchedFileName = row.matchedFileName();
        entity.duplicateCandidatesJson = writeJson(row.duplicateCandidates());
        entity.missingFieldsJson = writeJson(row.missingFields());
        entity.missingEvidenceJson = writeJson(row.missingEvidence());
        entity.validationCode = row.validationCode();
        entity.validationMessage = row.validationMessage();
        entity.suggestedAction =
                row.suggestedAction() == null ? "" : row.suggestedAction().name();
        entity.suggestedResult = row.suggestedResult().name();
        entity.suggestedAssetId = row.suggestedAssetId();
        entity.createdAt = row.createdAt();
        return entity;
    }

    /** 确认时只映射定位字段与处理结果，避免重复序列化每行的原始数据和候选信息。 */
    private ImportRowRow toResult(ImportRow row) {
        ImportRowRow entity = new ImportRowRow();
        entity.id = row.id();
        entity.workspaceId = row.workspaceId();
        entity.importJobId = row.importJobId();
        entity.chosenAction =
                row.chosenAction() == null ? "" : row.chosenAction().name();
        entity.targetAssetId = row.targetAssetId();
        entity.previousVersionId = row.previousVersionId();
        entity.resultStatus = row.resultStatus().name();
        entity.resultCode = row.resultCode();
        entity.resultMessage = row.resultMessage();
        entity.resultAssetId = row.resultAssetId();
        entity.resultVersionId = row.resultVersionId();
        entity.resultFileId = row.resultFileId();
        entity.updatedAt = row.updatedAt();
        return entity;
    }

    /** 将持久化行还原为领域导入任务。 */
    private ImportJob toDomain(ImportJobRow row) {
        Map<String, String> mapping = readJson(row.mappingJson, STRING_MAP);
        return ImportJob.reconstitute(
                row.id,
                row.workspaceId,
                row.batchId,
                ImportJobStatus.valueOf(row.status),
                row.originalName,
                row.sourceSizeBytes,
                row.sourceSha256,
                readJson(row.headersJson, STRING_LIST),
                mapping == null ? Map.of() : mapping,
                row.totalRows,
                new ImportSummary(
                        row.createdCount,
                        row.appendedCount,
                        row.linkedCount,
                        row.skippedCount,
                        row.pendingEvidenceCount,
                        row.failedCount),
                row.createdBy,
                row.createdAt,
                row.confirmedBy,
                row.confirmedAt,
                row.updatedAt,
                row.lockVersion);
    }

    /** 将持久化行还原为领域导入行。 */
    private ImportRow toDomain(ImportRowRow row) {
        Map<String, String> rawData = readJson(row.rawDataJson, STRING_MAP);
        List<String> tags = readJson(row.tagsJson, STRING_LIST);
        List<ImportCandidate> candidates = readJson(row.duplicateCandidatesJson, CANDIDATE_LIST);
        List<String> missingFields = readJson(row.missingFieldsJson, STRING_LIST);
        List<String> missingEvidence = readJson(row.missingEvidenceJson, STRING_LIST);
        return ImportRow.reconstitute(
                row.id,
                row.workspaceId,
                row.importJobId,
                row.rowNo,
                row.externalKey,
                rawData == null ? Map.of() : rawData,
                row.title,
                row.typeCode,
                row.fileKey,
                row.scenarioCode,
                tags == null ? List.of() : tags,
                row.sourceLabel,
                row.licenseRef,
                row.validFromRaw,
                row.validToRaw,
                row.validFrom,
                row.validUntil,
                row.uploadJobId,
                row.fileObjectId,
                row.matchedFileName,
                candidates == null ? List.of() : candidates,
                missingFields == null ? List.of() : missingFields,
                missingEvidence == null ? List.of() : missingEvidence,
                row.validationCode,
                row.validationMessage,
                blankToNull(row.suggestedAction) == null ? null : ConfirmAction.valueOf(row.suggestedAction),
                ImportSuggestion.valueOf(row.suggestedResult),
                row.suggestedAssetId,
                blankToNull(row.chosenAction) == null ? null : ConfirmAction.valueOf(row.chosenAction),
                row.targetAssetId,
                row.previousVersionId,
                ImportRowResult.valueOf(row.resultStatus),
                row.resultCode,
                row.resultMessage,
                row.resultAssetId,
                row.resultVersionId,
                row.resultFileId,
                row.createdAt,
                row.updatedAt);
    }

    /** 将数据库空字符串转为 null，便于还原未设置枚举。 */
    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    /** 使用配置的 ObjectMapper 将对象序列化为 JSON 文本。 */
    private String writeJson(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            // 序列化失败转换为非法状态异常并保留原始异常
            throw new IllegalStateException("导入数据 JSON 序列化失败", exception);
        }
    }

    /** 读取 JSON 文本并转换为目标类型。 */
    private <T> T readJson(String raw, TypeReference<T> type) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return json.readValue(raw, type);
        } catch (JsonProcessingException exception) {
            // 解析失败转换为非法状态异常并保留原始异常
            throw new IllegalStateException("导入数据 JSON 解析失败", exception);
        }
    }
}
