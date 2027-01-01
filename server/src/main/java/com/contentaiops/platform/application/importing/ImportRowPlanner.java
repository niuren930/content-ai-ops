package com.contentaiops.platform.application.importing;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.domain.asset.BusinessFields;
import com.contentaiops.platform.domain.file.ContentFile;
import com.contentaiops.platform.domain.file.InvalidFileException;
import com.contentaiops.platform.domain.file.SecurityStatus;
import com.contentaiops.platform.domain.importing.ImportCandidate;
import com.contentaiops.platform.domain.importing.ImportCandidateReason;
import com.contentaiops.platform.domain.importing.ImportRow;
import com.contentaiops.platform.domain.importing.ImportSuggestion;
import com.contentaiops.platform.domain.upload.ConfirmAction;
import com.contentaiops.platform.domain.upload.UploadJob;
import com.contentaiops.platform.domain.upload.UploadJobStatus;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * 导入行预览分析器：负责字段映射解析、逐行字段校验、批次内文件键匹配与新建/追加/关联/待补/失败建议。
 *
 * <p>只读取批次上传任务、文件与候选资产摘要，不产生任何写入；确认阶段的执行与幂等由导入应用服务负责。
 */
@Component
public class ImportRowPlanner {
    /** 只处理显式标记的扩展列，禁止将任意备注列自动带入正式版本。 */
    private static final String FIELD_PREFIX = "field.";

    /** 从冻结的原始行还原业务字段，空单元格按缺省处理，预览与确认共用同一规则。 */
    public static Map<String, String> businessFields(Map<String, String> row) {
        Map<String, String> result = new LinkedHashMap<>();
        row.forEach((header, value) -> {
            if (header.startsWith(FIELD_PREFIX) && !value.isBlank())
                result.put(header.substring(FIELD_PREFIX.length()), value);
        });
        return BusinessFields.freeze(result);
    }

    /** 规范目标字段顺序，同时也是字段映射与响应的稳定顺序。 */
    public static final List<String> TARGET_FIELDS = List.of(
            "external_key",
            "title",
            "type_code",
            "file_key",
            "scenario_code",
            "tags",
            "source_label",
            "license_ref",
            "valid_from",
            "valid_to");

    /** 导入必填字段：标题、类型编码与文件键。 */
    public static final List<String> REQUIRED_FIELDS = List.of("title", "type_code", "file_key");

    private static final Map<String, String> FIELD_LABELS = Map.ofEntries(
            Map.entry("external_key", "外部行键"),
            Map.entry("title", "标题"),
            Map.entry("type_code", "类型编码"),
            Map.entry("file_key", "文件键"),
            Map.entry("scenario_code", "场景编码"),
            Map.entry("tags", "标签"),
            Map.entry("source_label", "来源标签"),
            Map.entry("license_ref", "许可引用"),
            Map.entry("valid_from", "开始日期"),
            Map.entry("valid_to", "结束日期"));

    private static final Map<String, List<String>> HEADER_ALIASES = Map.ofEntries(
            Map.entry("external_key", List.of("external_key", "外部键", "外部行键")),
            Map.entry("title", List.of("title", "标题")),
            Map.entry("type_code", List.of("type_code", "类型", "资料类型", "资料类型编码")),
            Map.entry("file_key", List.of("file_key", "文件名", "文件键", "文件")),
            Map.entry("scenario_code", List.of("scenario_code", "场景", "场景编码")),
            Map.entry("tags", List.of("tags", "标签")),
            Map.entry("source_label", List.of("source_label", "来源", "来源标签")),
            Map.entry("license_ref", List.of("license_ref", "许可", "许可编号", "许可引用")),
            Map.entry("valid_from", List.of("valid_from", "有效期开始", "开始日期", "生效日期")),
            Map.entry("valid_to", List.of("valid_to", "有效期结束", "结束日期", "失效日期")));

    private static final Pattern CODE_PATTERN = Pattern.compile("[A-Za-z0-9._-]{1,64}");
    private static final String TAG_SEPARATOR_REGEX = "[;|,]";
    private static final int MAX_TAGS = 100;
    private static final int MAX_TAG_LENGTH = 100;
    private static final int MAX_MESSAGE_LENGTH = 1000;
    private static final int MAX_CANDIDATES = 10;

    /** 预览分析所需的候选资产与文件查询端口，由应用服务按当前用户可见范围实现。 */
    public interface CandidateLookup {
        /** 按文件对象查询同摘要的候选资产摘要。 */
        List<ImportCandidate> byFile(UUID fileId);

        /** 按标题查询同名候选资产摘要。 */
        List<ImportCandidate> byTitle(String title);

        /** 按文件对象 ID 查询文件对象；不存在时返回 null。 */
        ContentFile findFile(UUID fileId);

        /** 预览与确认共用领域规则，未配置规则的调用方沿用原行为。 */
        default void validateFields(String typeCode, Map<String, String> values) {}
    }

    /**
     * 解析字段映射：显式映射优先，其余目标字段按规范列名或中文别名自动识别。
     *
     * @param headers CSV 原始表头
     * @param requested 用户显式指定的目标字段到 CSV 列名映射，可为 null
     * @return 按 {@link #TARGET_FIELDS} 顺序排列的目标字段到实际表头列名映射
     */
    public Map<String, String> resolveMapping(List<String> headers, Map<String, String> requested) {
        Map<String, String> headerByExact = new LinkedHashMap<>();
        Map<String, String> headerByLower = new HashMap<>();
        for (String header : headers) {
            headerByExact.put(header, header);
            headerByLower.putIfAbsent(header.toLowerCase(Locale.ROOT), header);
        }
        Map<String, String> resolved = new LinkedHashMap<>();
        Set<String> usedHeaders = new HashSet<>();
        if (requested != null) {
            for (Map.Entry<String, String> entry : requested.entrySet()) {
                String target = entry.getKey() == null ? "" : entry.getKey().trim();
                if (!TARGET_FIELDS.contains(target)) {
                    throw new ApplicationExceptions.BadRequest("未知的字段映射目标：" + target);
                }
                if (entry.getValue() == null || entry.getValue().trim().isEmpty()) {
                    continue;
                }
                String actual = findHeader(
                        headerByExact, headerByLower, entry.getValue().trim());
                if (actual == null) {
                    throw new ApplicationExceptions.BadRequest(
                            "字段映射引用的 CSV 列不存在：" + entry.getValue().trim());
                }
                if (!usedHeaders.add(actual)) {
                    throw new ApplicationExceptions.BadRequest("CSV 列不能重复映射到多个目标字段：" + actual);
                }
                resolved.put(target, actual);
            }
        }
        for (String target : TARGET_FIELDS) {
            if (resolved.containsKey(target)) {
                continue;
            }
            for (String candidate : HEADER_ALIASES.getOrDefault(target, List.of(target))) {
                String actual = findHeader(headerByExact, headerByLower, candidate);
                if (actual != null && !usedHeaders.contains(actual)) {
                    resolved.put(target, actual);
                    usedHeaders.add(actual);
                    break;
                }
            }
        }
        List<String> missing = new ArrayList<>();
        for (String required : REQUIRED_FIELDS) {
            if (!resolved.containsKey(required)) {
                missing.add(required + "（" + FIELD_LABELS.get(required) + "）");
            }
        }
        if (!missing.isEmpty()) {
            throw new ApplicationExceptions.BadRequest("CSV 缺少必填列：" + String.join("、", missing));
        }
        if (usedHeaders.stream().anyMatch(header -> header.startsWith(FIELD_PREFIX))) {
            throw new ApplicationExceptions.BadRequest("field. 开头的业务字段列不能同时映射为基础字段");
        }
        Map<String, String> ordered = new LinkedHashMap<>();
        for (String target : TARGET_FIELDS) {
            String header = resolved.get(target);
            if (header != null) {
                ordered.put(target, header);
            }
        }
        return ordered;
    }

    /** 查找 CSV 表头，先精确匹配再忽略大小写匹配。 */
    private String findHeader(Map<String, String> exact, Map<String, String> lower, String candidate) {
        String exactMatch = exact.get(candidate);
        if (exactMatch != null) {
            return exactMatch;
        }
        return lower.get(candidate.toLowerCase(Locale.ROOT));
    }

    /** 对全部数据行生成预览结果，行号、字段匹配和重复候选均按输入顺序稳定输出。 */
    public List<ImportRow> planRows(
            UUID workspaceId,
            UUID importJobId,
            List<String> headers,
            List<ImportCsvParser.RawRecord> records,
            Map<String, String> mapping,
            List<UploadJob> batchJobs,
            ZoneId zone,
            CandidateLookup lookup,
            OffsetDateTime now) {
        Map<String, Integer> headerIndex = new HashMap<>();
        for (int index = 0; index < headers.size(); index++) {
            headerIndex.put(headers.get(index), index);
        }
        Map<String, List<UploadJob>> jobsByName = new HashMap<>();
        List<UploadJob> orderedJobs = new ArrayList<>(batchJobs);
        orderedJobs.sort(Comparator.comparing(UploadJob::createdAt)
                .thenComparing(job -> job.id().toString()));
        for (UploadJob job : orderedJobs) {
            jobsByName
                    .computeIfAbsent(job.originalName(), key -> new ArrayList<>())
                    .add(job);
        }
        Set<String> seenExternalKeys = new HashSet<>();
        Set<String> seenFileKeys = new HashSet<>();
        List<ImportRow> rows = new ArrayList<>();
        for (ImportCsvParser.RawRecord record : records) {
            rows.add(planRow(
                    workspaceId,
                    importJobId,
                    record,
                    headers,
                    headerIndex,
                    mapping,
                    jobsByName,
                    zone,
                    lookup,
                    seenExternalKeys,
                    seenFileKeys,
                    now));
        }
        return rows;
    }

    /** 分析单行：先校验字段与日期，再匹配批次文件、收集重复候选并给出建议。 */
    private ImportRow planRow(
            UUID workspaceId,
            UUID importJobId,
            ImportCsvParser.RawRecord record,
            List<String> headers,
            Map<String, Integer> headerIndex,
            Map<String, String> mapping,
            Map<String, List<UploadJob>> jobsByName,
            ZoneId zone,
            CandidateLookup lookup,
            Set<String> seenExternalKeys,
            Set<String> seenFileKeys,
            OffsetDateTime now) {
        Map<String, String> rawData = new LinkedHashMap<>();
        for (int index = 0; index < headers.size(); index++) {
            rawData.put(
                    headers.get(index),
                    index < record.fields().size() ? record.fields().get(index) : "");
        }
        String externalKey = mappedValue(record, headers, headerIndex, mapping, "external_key");
        String title = mappedValue(record, headers, headerIndex, mapping, "title");
        String typeCode = mappedValue(record, headers, headerIndex, mapping, "type_code");
        String fileKey = mappedValue(record, headers, headerIndex, mapping, "file_key");
        String scenarioCode = mappedValue(record, headers, headerIndex, mapping, "scenario_code");
        String tagsRaw = mappedValue(record, headers, headerIndex, mapping, "tags");
        String sourceLabel = mappedValue(record, headers, headerIndex, mapping, "source_label");
        String licenseRef = mappedValue(record, headers, headerIndex, mapping, "license_ref");
        String validFromRaw = mappedValue(record, headers, headerIndex, mapping, "valid_from");
        String validToRaw = mappedValue(record, headers, headerIndex, mapping, "valid_to");

        if (record.fields().size() != headers.size()) {
            return failedRow(
                    workspaceId,
                    importJobId,
                    record.rowNo(),
                    externalKey,
                    rawData,
                    title,
                    typeCode,
                    fileKey,
                    scenarioCode,
                    List.of(),
                    sourceLabel,
                    licenseRef,
                    validFromRaw,
                    validToRaw,
                    null,
                    null,
                    null,
                    null,
                    "",
                    List.of(),
                    missingEvidence(sourceLabel, licenseRef, validFromRaw, validToRaw),
                    "COLUMN_COUNT_MISMATCH",
                    "第 " + record.rowNo() + " 行列数与表头不一致：期望 " + headers.size() + " 列，实际 "
                            + record.fields().size() + " 列",
                    now);
        }

        // 必填字段与证据字段分开统计：缺必填直接失败，仅缺证据仍允许保存待补证据草稿。
        List<String> missingFields = new ArrayList<>();
        if (title.isEmpty()) {
            missingFields.add("title");
        }
        if (typeCode.isEmpty()) {
            missingFields.add("type_code");
        }
        if (fileKey.isEmpty()) {
            missingFields.add("file_key");
        }
        List<String> missingEvidence = missingEvidence(sourceLabel, licenseRef, validFromRaw, validToRaw);
        List<String> errors = new ArrayList<>();
        String firstCode = "";
        if (!missingFields.isEmpty()) {
            firstCode = "MISSING_FIELD";
            List<String> labels = new ArrayList<>();
            for (String field : missingFields) {
                labels.add(field + "（" + FIELD_LABELS.get(field) + "）");
            }
            errors.add("缺少必填字段：" + String.join("、", labels));
        }
        try {
            lookup.validateFields(typeCode, businessFields(rawData));
        } catch (IllegalArgumentException invalid) {
            firstCode = firstError(firstCode, "INVALID_FIELD");
            errors.add(invalid.getMessage());
        }
        List<String> tags = List.of();
        if (!tagsRaw.isEmpty()) {
            LinkedHashSet<String> parsedTags = new LinkedHashSet<>();
            String[] parts = tagsRaw.split(TAG_SEPARATOR_REGEX);
            for (String part : parts) {
                String tag = part.trim();
                if (!tag.isEmpty()) {
                    parsedTags.add(tag);
                }
                if (parsedTags.size() > MAX_TAGS) {
                    break;
                }
            }
            if (parsedTags.size() > MAX_TAGS || parsedTags.stream().anyMatch(tag -> tag.length() > MAX_TAG_LENGTH)) {
                firstCode = firstError(firstCode, "INVALID_FIELD");
                errors.add("标签最多 " + MAX_TAGS + " 项且每项不能超过 " + MAX_TAG_LENGTH + " 个字符");
            } else {
                tags = List.copyOf(parsedTags);
            }
        }
        if (externalKey.length() > 128) {
            firstCode = firstError(firstCode, "INVALID_FIELD");
            errors.add("external_key 不能超过 128 个字符");
        }
        if (title.length() > 512) {
            firstCode = firstError(firstCode, "INVALID_FIELD");
            errors.add("标题不能超过 512 个字符");
        }
        if (!typeCode.isEmpty() && !CODE_PATTERN.matcher(typeCode).matches()) {
            firstCode = firstError(firstCode, "INVALID_FIELD");
            errors.add("类型编码必须是 1 至 64 位字母、数字或 ._-");
        }
        if (!scenarioCode.isEmpty() && !CODE_PATTERN.matcher(scenarioCode).matches()) {
            firstCode = firstError(firstCode, "INVALID_FIELD");
            errors.add("场景编码必须是 1 至 64 位字母、数字或 ._-");
        }
        if (sourceLabel.length() > 2000) {
            firstCode = firstError(firstCode, "INVALID_FIELD");
            errors.add("来源标签不能超过 2000 个字符");
        }
        if (licenseRef.length() > 2000) {
            firstCode = firstError(firstCode, "INVALID_FIELD");
            errors.add("许可引用不能超过 2000 个字符");
        }
        // 业务日期按工作空间时区解析；结束日包含当天，因此转换为次日零点作为排他上限。
        OffsetDateTime validFrom = null;
        OffsetDateTime validUntil = null;
        LocalDate fromDate = null;
        LocalDate toDate = null;
        if (!validFromRaw.isEmpty()) {
            try {
                fromDate = LocalDate.parse(validFromRaw);
                validFrom = fromDate.atStartOfDay(zone).toOffsetDateTime().withOffsetSameInstant(ZoneOffset.UTC);
            } catch (DateTimeParseException exception) {
                firstCode = firstError(firstCode, "INVALID_DATE");
                errors.add("valid_from 必须是 yyyy-MM-dd 格式的有效日期");
            }
        }
        if (!validToRaw.isEmpty()) {
            try {
                toDate = LocalDate.parse(validToRaw);
                validUntil =
                        toDate.plusDays(1).atStartOfDay(zone).toOffsetDateTime().withOffsetSameInstant(ZoneOffset.UTC);
            } catch (DateTimeParseException exception) {
                firstCode = firstError(firstCode, "INVALID_DATE");
                errors.add("valid_to 必须是 yyyy-MM-dd 格式的有效日期");
            }
        }
        if (fromDate != null && toDate != null && fromDate.isAfter(toDate)) {
            firstCode = firstError(firstCode, "INVALID_DATE_RANGE");
            errors.add("valid_to 不能早于 valid_from");
        }
        String normalizedFileKey = "";
        if (!fileKey.isEmpty()) {
            if (looksLikePathOrUrl(fileKey)) {
                firstCode = firstError(firstCode, "INVALID_FILE_KEY");
                errors.add("file_key 只能是本次上传批次中的文件名，不能包含路径或外部地址");
            } else {
                try {
                    normalizedFileKey = ContentFile.normalizeOriginalName(fileKey);
                } catch (InvalidFileException exception) {
                    firstCode = firstError(firstCode, "INVALID_FILE_KEY");
                    errors.add("file_key 长度不能超过 512 个字符");
                }
            }
        }
        if (!errors.isEmpty()) {
            return failedRow(
                    workspaceId,
                    importJobId,
                    record.rowNo(),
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
                    null,
                    null,
                    "",
                    missingFields,
                    missingEvidence,
                    firstCode,
                    joinMessages(errors),
                    now);
        }
        // 基础校验通过后再登记行键与文件键，重复引用只让后续行失败，不覆盖首行结果。
        if (!externalKey.isEmpty() && seenExternalKeys.contains(externalKey)) {
            return failedRow(
                    workspaceId,
                    importJobId,
                    record.rowNo(),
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
                    null,
                    null,
                    "",
                    missingFields,
                    missingEvidence,
                    "DUPLICATE_EXTERNAL_KEY",
                    "external_key 在本次导入中重复：" + externalKey,
                    now);
        }
        if (seenFileKeys.contains(normalizedFileKey)) {
            return failedRow(
                    workspaceId,
                    importJobId,
                    record.rowNo(),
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
                    null,
                    null,
                    "",
                    missingFields,
                    missingEvidence,
                    "DUPLICATE_FILE_KEY",
                    "file_key 在本次导入中被多行引用：" + fileKey,
                    now);
        }
        if (!externalKey.isEmpty()) {
            seenExternalKeys.add(externalKey);
        }
        seenFileKeys.add(normalizedFileKey);

        // 文件键只在指定批次内按规范化文件名匹配，仅待确认或已登记任务可作为导入来源。
        List<UploadJob> namedJobs = jobsByName.getOrDefault(normalizedFileKey, List.of());
        List<UploadJob> eligibleJobs = namedJobs.stream()
                .filter(job ->
                        job.status() == UploadJobStatus.READY_FOR_CONFIRM || job.status() == UploadJobStatus.IMPORTED)
                .toList();
        if (eligibleJobs.isEmpty()) {
            if (namedJobs.isEmpty()) {
                return failedRow(
                        workspaceId,
                        importJobId,
                        record.rowNo(),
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
                        null,
                        null,
                        normalizedFileKey,
                        missingFields,
                        missingEvidence,
                        "FILE_NOT_FOUND",
                        "file_key 未匹配到本批次已上传的文件：" + fileKey,
                        now);
            }
            UploadJob latest = namedJobs.get(namedJobs.size() - 1);
            String code;
            String message;
            switch (latest.status()) {
                case QUARANTINED -> {
                    code = "FILE_QUARANTINED";
                    message = "文件已隔离，无法导入：" + reasonOf(latest);
                }
                case CANCELLED -> {
                    code = "FILE_CANCELLED";
                    message = "文件已取消，无法导入：" + fileKey;
                }
                default -> {
                    code = "FILE_PRECHECK_FAILED";
                    message = "文件预检失败，无法导入：" + reasonOf(latest);
                }
            }
            return failedRow(
                    workspaceId,
                    importJobId,
                    record.rowNo(),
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
                    null,
                    null,
                    normalizedFileKey,
                    missingFields,
                    missingEvidence,
                    code,
                    message,
                    now);
        }
        Set<String> distinctFiles = new HashSet<>();
        for (UploadJob job : eligibleJobs) {
            distinctFiles.add(job.sha256() == null ? "job:" + job.id() : job.sha256());
        }
        if (distinctFiles.size() > 1) {
            return failedRow(
                    workspaceId,
                    importJobId,
                    record.rowNo(),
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
                    null,
                    null,
                    normalizedFileKey,
                    missingFields,
                    missingEvidence,
                    "AMBIGUOUS_FILE_KEY",
                    "本批次存在多个同名但内容不同的文件，无法确定映射：" + fileKey,
                    now);
        }
        UploadJob matchedJob = chooseJob(eligibleJobs);
        ContentFile file = matchedJob.fileObjectId() == null ? null : lookup.findFile(matchedJob.fileObjectId());
        if (file == null) {
            return failedRow(
                    workspaceId,
                    importJobId,
                    record.rowNo(),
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
                    matchedJob.id(),
                    null,
                    normalizedFileKey,
                    missingFields,
                    missingEvidence,
                    "FILE_NOT_FOUND",
                    "匹配到的文件对象不存在，请重新上传：" + fileKey,
                    now);
        }
        if (file.lifecycleStatus() != com.contentaiops.platform.domain.file.FileLifecycleStatus.ACTIVE) {
            return failedRow(
                    workspaceId,
                    importJobId,
                    record.rowNo(),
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
                    matchedJob.id(),
                    file.id(),
                    normalizedFileKey,
                    missingFields,
                    missingEvidence,
                    "FILE_ARCHIVED",
                    "文件已归档或物理清理，禁止导入：" + fileKey,
                    now);
        }
        if (file.securityStatus() == SecurityStatus.INFECTED) {
            return failedRow(
                    workspaceId,
                    importJobId,
                    record.rowNo(),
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
                    matchedJob.id(),
                    file.id(),
                    normalizedFileKey,
                    missingFields,
                    missingEvidence,
                    "FILE_BLOCKED",
                    "文件存在安全风险，禁止导入：" + fileKey,
                    now);
        }
        if (file.securityStatus() == SecurityStatus.SCAN_FAILED) {
            return failedRow(
                    workspaceId,
                    importJobId,
                    record.rowNo(),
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
                    matchedJob.id(),
                    file.id(),
                    normalizedFileKey,
                    missingFields,
                    missingEvidence,
                    "FILE_SCAN_FAILED",
                    "文件安全扫描失败，禁止导入：" + fileKey,
                    now);
        }
        // 先按文件摘要收集同内容候选，再补充同名异文候选，并按资产去重保留更具体的重复原因。
        List<ImportCandidate> candidates = new ArrayList<>();
        Set<UUID> seenAssetIds = new HashSet<>();
        for (ImportCandidate candidate : lookup.byFile(file.id())) {
            if (seenAssetIds.add(candidate.assetId())) {
                candidates.add(candidate);
            }
        }
        for (ImportCandidate candidate : lookup.byTitle(title)) {
            if (seenAssetIds.add(candidate.assetId())) {
                candidates.add(candidate);
            }
        }
        // 只有草稿资产可被关联或追加版本；建议优先级：同摘要草稿 > 同名草稿 > 待补证据 > 新建。
        ImportCandidate draftDuplicate = firstDraftCandidate(candidates, ImportCandidateReason.DUPLICATE_CONTENT);
        ImportCandidate draftSameTitle = firstDraftCandidate(candidates, ImportCandidateReason.SAME_TITLE);
        ConfirmAction suggestedAction;
        ImportSuggestion suggestedResult;
        UUID suggestedAssetId = null;
        if (draftDuplicate != null) {
            suggestedAction = ConfirmAction.LINK_EXISTING;
            suggestedResult = ImportSuggestion.LINK_EXISTING;
            suggestedAssetId = draftDuplicate.assetId();
        } else if (draftSameTitle != null) {
            suggestedAction = ConfirmAction.APPEND_VERSION;
            suggestedResult =
                    missingEvidence.isEmpty() ? ImportSuggestion.APPEND_VERSION : ImportSuggestion.PENDING_EVIDENCE;
            suggestedAssetId = draftSameTitle.assetId();
        } else if (!missingEvidence.isEmpty()) {
            suggestedAction = ConfirmAction.CREATE_ASSET;
            suggestedResult = ImportSuggestion.PENDING_EVIDENCE;
        } else {
            suggestedAction = ConfirmAction.CREATE_ASSET;
            suggestedResult = ImportSuggestion.CREATE_ASSET;
        }
        // 展示候选截断到上限，但建议计算已基于完整候选集合完成，避免长列表挤出草稿目标。
        List<ImportCandidate> displayCandidates = candidates.size() > MAX_CANDIDATES
                ? List.copyOf(candidates.subList(0, MAX_CANDIDATES))
                : List.copyOf(candidates);
        return ImportRow.preview(
                workspaceId,
                importJobId,
                record.rowNo(),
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
                matchedJob.id(),
                file.id(),
                normalizedFileKey,
                displayCandidates,
                missingFields,
                missingEvidence,
                "",
                "",
                suggestedAction,
                suggestedResult,
                suggestedAssetId,
                now);
    }

    /** 读取映射后的单元格文本并去除首尾空白。 */
    private String mappedValue(
            ImportCsvParser.RawRecord record,
            List<String> headers,
            Map<String, Integer> headerIndex,
            Map<String, String> mapping,
            String target) {
        String header = mapping.get(target);
        if (header == null) {
            return "";
        }
        Integer index = headerIndex.get(header);
        if (index == null || index >= record.fields().size()) {
            return "";
        }
        String value = record.fields().get(index);
        return value == null ? "" : value.trim();
    }

    /** 计算缺失的来源与许可证据字段列表。 */
    private List<String> missingEvidence(
            String sourceLabel, String licenseRef, String validFromRaw, String validToRaw) {
        List<String> missing = new ArrayList<>();
        if (sourceLabel.isEmpty()) {
            missing.add("source_label");
        }
        if (licenseRef.isEmpty()) {
            missing.add("license_ref");
        }
        if (validFromRaw.isEmpty()) {
            missing.add("valid_from");
        }
        if (validToRaw.isEmpty()) {
            missing.add("valid_to");
        }
        return missing;
    }

    /** 构造校验失败的导入行，保留解析出的字段和缺失项便于预览定位。 */
    private ImportRow failedRow(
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
            List<String> missingFields,
            List<String> missingEvidence,
            String validationCode,
            String validationMessage,
            OffsetDateTime now) {
        return ImportRow.preview(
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
                List.of(),
                missingFields,
                missingEvidence,
                validationCode,
                truncate(validationMessage, MAX_MESSAGE_LENGTH),
                null,
                ImportSuggestion.FAILED,
                null,
                now);
    }

    /** 从同内容、同摘要的多个上传任务中选择最近创建的待确认任务，否则取最近创建的已登记任务。 */
    private UploadJob chooseJob(List<UploadJob> eligibleJobs) {
        List<UploadJob> ready = eligibleJobs.stream()
                .filter(job -> job.status() == UploadJobStatus.READY_FOR_CONFIRM)
                .toList();
        List<UploadJob> pool = ready.isEmpty() ? eligibleJobs : ready;
        return pool.get(pool.size() - 1);
    }

    /** 返回首个指定原因且处于草稿状态的候选资产。 */
    private ImportCandidate firstDraftCandidate(List<ImportCandidate> candidates, ImportCandidateReason reason) {
        for (ImportCandidate candidate : candidates) {
            if (candidate.reason() == reason && "DRAFT".equals(candidate.status())) {
                return candidate;
            }
        }
        return null;
    }

    /** 判断 file_key 是否包含路径、盘符或外部地址特征。 */
    private boolean looksLikePathOrUrl(String value) {
        return value.contains("/")
                || value.contains("\\")
                || value.contains(":")
                || value.startsWith("~")
                || value.equals(".")
                || value.equals("..");
    }

    /** 记录首个错误代码，后续错误不覆盖。 */
    private String firstError(String current, String candidate) {
        return current.isEmpty() ? candidate : current;
    }

    /** 合并多条校验错误为单条中文说明。 */
    private String joinMessages(List<String> errors) {
        return String.join("；", errors);
    }

    /** 优先返回失败原因说明，空时回退用途未知的上传任务原因代码。 */
    private String reasonOf(UploadJob job) {
        return job.failureReason().isBlank() ? job.failureCode() : job.failureReason();
    }

    /** 按数据库列长度截断提示文本。 */
    private String truncate(String value, int maxLength) {
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}
