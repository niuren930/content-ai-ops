package com.contentaiops.platform.application.importing;

import com.contentaiops.platform.application.asset.AssetApplicationService;
import com.contentaiops.platform.application.asset.AssetVersionApplicationService;
import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.command.CommandIdempotencyService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.extension.CoverageExtensions;
import com.contentaiops.platform.application.extension.IndustryQuality;
import com.contentaiops.platform.application.file.AssetFileApplicationService;
import com.contentaiops.platform.application.file.FileUploadCommand;
import com.contentaiops.platform.application.file.FileUploadPolicy;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.pagination.PageResult;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.application.port.out.asset.AssetVersionRepository;
import com.contentaiops.platform.application.port.out.extension.QualityRepository;
import com.contentaiops.platform.application.port.out.file.AssetFileRepository;
import com.contentaiops.platform.application.port.out.file.ContentFileRepository;
import com.contentaiops.platform.application.port.out.importing.ImportJobRepository;
import com.contentaiops.platform.application.port.out.upload.UploadJobRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workspace.ContentScope;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.application.workspace.WorkspaceContext;
import com.contentaiops.platform.domain.asset.Asset;
import com.contentaiops.platform.domain.asset.AssetStatus;
import com.contentaiops.platform.domain.asset.AssetVersion;
import com.contentaiops.platform.domain.asset.SourceLicense;
import com.contentaiops.platform.domain.asset.VersionContent;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.command.CommandOperation;
import com.contentaiops.platform.domain.file.AssetFile;
import com.contentaiops.platform.domain.file.ContentFile;
import com.contentaiops.platform.domain.file.SecurityStatus;
import com.contentaiops.platform.domain.importing.ImportCandidate;
import com.contentaiops.platform.domain.importing.ImportCandidateReason;
import com.contentaiops.platform.domain.importing.ImportJob;
import com.contentaiops.platform.domain.importing.ImportJobStatus;
import com.contentaiops.platform.domain.importing.ImportRow;
import com.contentaiops.platform.domain.importing.ImportRowResult;
import com.contentaiops.platform.domain.importing.ImportSuggestion;
import com.contentaiops.platform.domain.importing.ImportSummary;
import com.contentaiops.platform.domain.upload.ConfirmAction;
import com.contentaiops.platform.domain.upload.UploadBatch;
import com.contentaiops.platform.domain.upload.UploadJob;
import com.contentaiops.platform.domain.upload.UploadJobStatus;
import com.contentaiops.platform.domain.workspace.Workspace;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * CSV 批量导入用例：解析与字段映射、逐行预览、按批次内文件匹配、重复候选提示、逐行确认与幂等对账。
 *
 * <p>预览只读取上传批次、文件与候选资产，不写入资产或版本；确认时按行写入草稿资产/版本或关联文件，并汇总新建、追加、关联、跳过、待补证据和失败数量。
 */
@Service
public class ImportApplicationService {
    private static final int COPY_BUFFER_SIZE = 8192;

    private final ImportJobRepository importJobs;
    private final UploadJobRepository uploadJobs;
    private final AssetRepository assets;
    private final AssetVersionRepository versions;
    private final ContentFileRepository files;
    private final AssetFileRepository attachments;
    private final WorkspaceRepository workspaces;
    private final WorkspaceAccessService access;
    private final AuditService audit;
    private final AssetApplicationService assetService;
    private final AssetVersionApplicationService versionService;
    private final AssetFileApplicationService fileService;
    private final ImportCsvParser parser;
    private final ImportRowPlanner planner;
    private final ImportPolicy importPolicy;
    private final FileUploadPolicy filePolicy;
    private final Clock clock;
    /** 已接入创建命令的持久化幂等回执。 */
    private final CommandIdempotencyService commands;
    /** 导入行和原生版本使用同一套类型归属检查。 */
    private final IndustryQuality quality;
    /** 只在批次级读取行业配置。 */
    private final CoverageExtensions industry;
    /** 保存预览时看到的配置代次。 */
    private final QualityRepository bindings;

    /** 注入导入任务所需仓储、上传批次、资产用例、权限、审计、解析器与策略依赖。 */
    public ImportApplicationService(
            ImportJobRepository importJobs,
            UploadJobRepository uploadJobs,
            AssetRepository assets,
            AssetVersionRepository versions,
            ContentFileRepository files,
            AssetFileRepository attachments,
            WorkspaceRepository workspaces,
            WorkspaceAccessService access,
            AuditService audit,
            AssetApplicationService assetService,
            AssetVersionApplicationService versionService,
            AssetFileApplicationService fileService,
            ImportCsvParser parser,
            ImportRowPlanner planner,
            ImportPolicy importPolicy,
            FileUploadPolicy filePolicy,
            Clock clock,
            CommandIdempotencyService commands,
            IndustryQuality quality,
            CoverageExtensions industry,
            QualityRepository bindings) {
        this.quality = quality;
        this.industry = industry;
        this.bindings = bindings;
        this.importJobs = importJobs;
        this.uploadJobs = uploadJobs;
        this.assets = assets;
        this.versions = versions;
        this.files = files;
        this.attachments = attachments;
        this.workspaces = workspaces;
        this.access = access;
        this.audit = audit;
        this.assetService = assetService;
        this.versionService = versionService;
        this.fileService = fileService;
        this.parser = parser;
        this.planner = planner;
        this.importPolicy = importPolicy;
        this.filePolicy = filePolicy;
        this.clock = clock;
        this.commands = commands;
    }

    /** 与数据库保存的微秒精度对齐，避免首次响应与重放时的任务和行时间不同。 */
    private OffsetDateTime importTime() {
        return OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    }

    /** 接收 UTF-8 CSV 并生成逐行预览；file_key 只能匹配指定上传批次内的文件。 */
    @Transactional
    public ImportJobDetail create(
            UUID workspaceId,
            UUID batchId,
            FileUploadCommand command,
            Map<String, String> requestedMapping,
            UUID actorId,
            RequestMetadata request) {
        if (command == null || command.content() == null) {
            access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
            throw new ApplicationExceptions.BadRequest(ErrorMessages.IMPORT_FILE_REQUIRED);
        }
        try (InputStream input = command.content()) {
            return createWithContent(workspaceId, batchId, command, input, requestedMapping, actorId, request);
        } catch (IOException exception) {
            throw new ApplicationExceptions.StorageFailure(ErrorMessages.FILE_READ_FAILED, exception);
        }
    }

    /** CSV 创建重试绑定实际字节摘要、批次、文件名和映射；确认后的重放仍返回原任务当前状态。 */
    @Transactional
    public ImportJobDetail create(
            UUID workspaceId,
            UUID batchId,
            FileUploadCommand command,
            Map<String, String> requestedMapping,
            UUID requestKey,
            UUID actorId,
            RequestMetadata request) {
        try (InputStream input = command.content()) {
            access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
            workspaces.lockQualification(workspaceId);
            var context = access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
            if (batchId == null) throw new ApplicationExceptions.BadRequest(ErrorMessages.IMPORT_BATCH_REQUIRED);
            var batch = uploadJobs
                    .findBatch(workspaceId, batchId)
                    .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.UPLOAD_BATCH_NOT_FOUND));
            if (ContentScope.restrictedFileWriter(context) != null
                    && !batch.createdBy().equals(actorId))
                throw new ApplicationExceptions.NotFound(ErrorMessages.UPLOAD_BATCH_NOT_FOUND);
            byte[] bytes = readAll(input);
            UUID id = commands.execute(
                    workspaceId,
                    actorId,
                    CommandOperation.IMPORT_PREVIEW_CREATE,
                    requestKey,
                    Map.of(
                            "batchId",
                            batchId,
                            "originalName",
                            ContentFile.normalizeOriginalName(command.originalName()),
                            "sha256",
                            sha256(bytes),
                            "mapping",
                            requestedMapping == null ? Map.of() : requestedMapping),
                    request,
                    () -> create(
                                    workspaceId,
                                    batchId,
                                    new FileUploadCommand(
                                            command.originalName(),
                                            command.contentType(),
                                            bytes.length,
                                            new java.io.ByteArrayInputStream(bytes)),
                                    requestedMapping,
                                    actorId,
                                    request)
                            .job()
                            .id());
            var job = requireVisible(context, id);
            if (ContentScope.restrictedFileWriter(context) != null
                    && !job.createdBy().equals(actorId))
                throw new ApplicationExceptions.NotFound(ErrorMessages.IMPORT_JOB_NOT_FOUND);
            return new ImportJobDetail(job, importJobs.findRows(workspaceId, id));
        } catch (IOException error) {
            throw new ApplicationExceptions.StorageFailure(ErrorMessages.FILE_READ_FAILED, error);
        }
    }

    /** 在调用方持有上传流所有权期间执行权限校验、批次检查、解析预览与任务落库。 */
    private ImportJobDetail createWithContent(
            UUID workspaceId,
            UUID batchId,
            FileUploadCommand command,
            InputStream input,
            Map<String, String> requestedMapping,
            UUID actorId,
            RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        workspaces.lockQualification(workspaceId);
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        if (batchId == null) {
            throw new ApplicationExceptions.BadRequest(ErrorMessages.IMPORT_BATCH_REQUIRED);
        }
        UploadBatch batch = uploadJobs
                .findBatch(context.workspaceId(), batchId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.UPLOAD_BATCH_NOT_FOUND));
        if (ContentScope.restrictedFileWriter(context) != null
                && !batch.createdBy().equals(actorId)) {
            throw new ApplicationExceptions.NotFound(ErrorMessages.UPLOAD_BATCH_NOT_FOUND);
        }
        String originalName = ContentFile.normalizeOriginalName(command.originalName());
        if (!originalName.toLowerCase(Locale.ROOT).endsWith(".csv")) {
            throw new ApplicationExceptions.BadRequest(ErrorMessages.IMPORT_CSV_ONLY);
        }
        if (command.declaredSizeBytes() > filePolicy.maxFileSizeBytes()) {
            throw new ApplicationExceptions.BadRequest(ErrorMessages.fileTooLarge(filePolicy.maxFileSizeBytes()));
        }
        byte[] content = readAll(input);
        // 重新按服务端策略限制 CSV 实际大小与空文件，避免仅信任客户端声明。
        if (content.length > filePolicy.maxFileSizeBytes()) {
            throw new ApplicationExceptions.BadRequest(ErrorMessages.fileTooLarge(filePolicy.maxFileSizeBytes()));
        }
        if (content.length == 0) {
            throw new ApplicationExceptions.BadRequest("CSV 文件内容不能为空");
        }
        // 先做结构化解析与字段映射，再读取批次文件与候选资产生成预览。
        ImportCsvParser.ParsedCsv parsed = parser.parse(content, importPolicy.maxRows());
        Map<String, String> mapping = planner.resolveMapping(parsed.headers(), requestedMapping);
        ZoneId zone = resolveZone(context.workspaceId());
        // 受派范围成员只能匹配本人上传的批次文件，候选资产也限定为本人可写范围。
        UUID createdByFilter = ContentScope.restrictedReader(context, WorkspacePermission.FILE_WRITE);
        List<UploadJob> batchJobs = uploadJobs.listByBatch(context.workspaceId(), batchId, createdByFilter);
        // 导入匹配同时暴露资产标题并允许选作目标，只能取读取与编辑范围的交集。
        UUID ownerFilter = ContentScope.restrictedActor(context) == null
                ? ContentScope.restrictedWriter(context)
                : context.actorId();
        // 预览使用同一目录快照，不能为每一行重复读取类型配置。
        var rules = typeRules(context.workspaceId());
        var reserved = industry.schemaTypes();
        ImportRowPlanner.CandidateLookup lookup = new ImportRowPlanner.CandidateLookup() {
            /** 将必填缺失和选项无效记录为单行错误。 */
            @Override
            public void validateFields(String typeCode, Map<String, String> values) {
                var rule = rules.get(typeCode);
                if (reserved.contains(typeCode) && (rule == null || rule.industry() == null))
                    throw new IllegalArgumentException("该行业类型尚未启用");
                if (rule != null) rule.normalize(values);
            }
            /** 查询同摘要文件已关联且当前用户可写的候选资产。 */
            @Override
            public List<ImportCandidate> byFile(UUID fileId) {
                if (!context.membership().allows(WorkspacePermission.ASSET_READ)) return List.of();
                return assets.findCandidatesByFile(context.workspaceId(), fileId, ownerFilter).stream()
                        .map(asset -> new ImportCandidate(
                                asset.id(),
                                asset.title(),
                                asset.status().name(),
                                ImportCandidateReason.DUPLICATE_CONTENT))
                        .toList();
            }

            /** 查询同名且当前用户可写的候选资产，用于提示同名异文。 */
            @Override
            public List<ImportCandidate> byTitle(String title) {
                if (!context.membership().allows(WorkspacePermission.ASSET_READ)) return List.of();
                return assets.findCandidatesByTitle(context.workspaceId(), title, ownerFilter).stream()
                        .map(asset -> new ImportCandidate(
                                asset.id(), asset.title(), asset.status().name(), ImportCandidateReason.SAME_TITLE))
                        .toList();
            }

            /** 按工作空间读取文件对象，不存在时返回空供行级失败。 */
            @Override
            public ContentFile findFile(UUID fileId) {
                return files.findById(context.workspaceId(), fileId).orElse(null);
            }
        };
        OffsetDateTime now = importTime();
        ImportJob job = ImportJob.preview(
                context.workspaceId(),
                batchId,
                originalName,
                content.length,
                sha256(content),
                parsed.headers(),
                mapping,
                parsed.records().size(),
                actorId,
                now);
        // 预览阶段只读：逐行计算文件匹配、缺失项、重复候选和建议，不写入资产或版本。
        List<ImportRow> rows = planner.planRows(
                context.workspaceId(),
                job.id(),
                parsed.headers(),
                parsed.records(),
                mapping,
                batchJobs,
                zone,
                lookup,
                now);
        importJobs.create(job);
        importJobs.createRows(rows);
        rows.stream()
                .map(ImportRow::typeCode)
                .distinct()
                .map(rules::get)
                .filter(r -> r != null && r.industry() != null)
                .forEach(r -> bindings.capture(
                        context.workspaceId(),
                        job.id(),
                        r.code(),
                        r.industry().module(),
                        r.industry().epoch()));
        audit.recordSuccess(
                AuditContext.actor(context.workspaceId(), context.actorId(), request),
                AuditAction.IMPORT_JOB_CREATE,
                "ImportJob",
                job.id());
        return new ImportJobDetail(job, rows);
    }

    /** 分页查询当前用户可见的导入任务，支持批次与状态筛选。 */
    @Transactional(readOnly = true)
    public PageResult<ImportJob> list(
            UUID workspaceId,
            UUID batchId,
            ImportJobStatus status,
            PageRequest page,
            UUID actorId,
            RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        UUID createdBy = ContentScope.restrictedReader(context, WorkspacePermission.FILE_WRITE);
        List<ImportJob> fetched =
                importJobs.list(context.workspaceId(), createdBy, batchId, status, page.offset(), page.fetchSize());
        return PageResult.fromFetched(fetched, page);
    }

    /** 复用导入详情的当前空间和本人范围校验，导出时重新读取确认结果。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public byte[] errors(UUID workspaceId, UUID importJobId, UUID actorId, RequestMetadata request) {
        var detail = get(workspaceId, importJobId, actorId, request);
        var bytes = ImportErrorCsv.encode(detail.rows());
        audit.recordReadSuccess(
                AuditContext.actor(workspaceId, actorId, request),
                AuditAction.IMPORT_ERRORS_DOWNLOAD,
                "ImportJob",
                importJobId);
        return bytes;
    }

    /** 查询单个导入任务详情与逐行预览/结果。 */
    @Transactional(readOnly = true)
    public ImportJobDetail get(UUID workspaceId, UUID importJobId, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        ImportJob job = requireVisible(context, importJobId);
        return new ImportJobDetail(job, importJobs.findRows(context.workspaceId(), job.id()));
    }

    /**
     * 确认导入任务并逐行写入草稿资产/版本或关联文件。
     *
     * <p>同一导入任务重复确认且选择一致时返回首次结果；选择不一致返回 409。未提交逐行选择的行按预览建议动作执行，入参与结果可直接对账。
     */
    @Transactional
    public ImportJobDetail confirm(
            UUID workspaceId,
            UUID importJobId,
            List<ImportRowDecision> decisions,
            UUID actorId,
            RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        // 文件生命周期和行级预校验在同一空间资格水位下，禁止预校验后被并发归档。
        workspaces.lockQualification(workspaceId);
        context = access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        // 锁定导入任务行串行化并发确认；受派范围成员只能确认本人创建的导入任务。
        ImportJob job = importJobs
                .lockById(context.workspaceId(), importJobId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.IMPORT_JOB_NOT_FOUND));
        if (ContentScope.restrictedFileWriter(context) != null
                && !job.createdBy().equals(actorId)) {
            throw new ApplicationExceptions.NotFound(ErrorMessages.IMPORT_JOB_NOT_FOUND);
        }
        List<ImportRow> rows = importJobs.findRows(context.workspaceId(), job.id());
        Map<Integer, ImportRowDecision> decisionsByRow = validateDecisions(decisions, rows);
        Map<Integer, ResolvedDecision> resolvedByRow = new LinkedHashMap<>();
        for (ImportRow row : rows) {
            resolvedByRow.put(row.rowNo(), resolve(row, decisionsByRow.get(row.rowNo())));
        }
        // 已确认任务按首次选择做幂等比对：一致返回首次结果，不一致返回冲突。
        if (job.status() == ImportJobStatus.CONFIRMED) {
            verifyConfirmedSelection(rows, resolvedByRow);
            return new ImportJobDetail(job, rows);
        }
        OffsetDateTime now = importTime();
        // 只要存在实际写入行，就在开始写入前校验 ASSET_WRITE，避免中途失败触发整批回滚。
        boolean needsAssetWrite = rows.stream().anyMatch(row -> {
            ResolvedDecision resolved = resolvedByRow.get(row.rowNo());
            return resolved.action() != null
                    && resolved.action() != ConfirmAction.SKIP
                    && row.suggestedResult() != ImportSuggestion.FAILED;
        });
        if (needsAssetWrite) {
            access.require(context.workspaceId(), actorId, WorkspacePermission.ASSET_WRITE, request);
        }
        Map<UUID, UploadJob> lockedJobs = lockUploadJobs(context, rows, resolvedByRow);
        UUID restrictedActor = ContentScope.restrictedActor(context);
        UUID restrictedWriter = ContentScope.restrictedWriter(context);
        // 第一阶段只做逐行目标与权限预校验，把可预期的业务失败收敛为行级结果。
        List<RowOutcome> outcomes = new ArrayList<>();
        var rules = typeRules(context.workspaceId());
        var captured = bindings.selections(workspaceId, job.id()).stream()
                .collect(java.util.stream.Collectors.toMap(
                        QualityRepository.Selection::typeCode, QualityRepository.Selection::epoch));
        var reserved = industry.schemaTypes();
        for (ImportRow row : rows) {
            RowOutcome outcome = planOutcome(
                    context, row, resolvedByRow.get(row.rowNo()), lockedJobs, restrictedActor, restrictedWriter);
            // 仅新建与追加版本需要复核配置，预览后的规则变更不能拖累其余行。
            var rule = rules.get(row.typeCode());
            if (outcome.kind == RowKind.CREATE || outcome.kind == RowKind.APPEND) {
                try {
                    var policy = rule == null ? null : rule.industry();
                    if (!Objects.equals(
                                    captured.get(row.typeCode()), policy == null ? null : Long.valueOf(policy.epoch()))
                            || reserved.contains(row.typeCode()) && policy == null)
                        throw new IllegalArgumentException("行业配置已变更，请重新预览 CSV");
                    if (rule != null) rule.normalize(ImportRowPlanner.businessFields(row.rawData()));
                    if (outcome.kind == RowKind.APPEND)
                        quality.verifyType(workspaceId, outcome.targetAssetId, row.typeCode());
                } catch (IllegalArgumentException | ApplicationExceptions.Conflict invalid) {
                    outcome = RowOutcome.failed(
                            row,
                            outcome.chosenAction,
                            outcome.targetAssetId,
                            outcome.previousVersionId,
                            "INVALID_FIELD",
                            invalid.getMessage());
                }
            }
            outcomes.add(outcome);
        }
        // 第二阶段按行序执行写入；内层服务出现并发冲突时整个事务回滚，任务保持待确认可重试。
        for (RowOutcome outcome : outcomes) {
            executeOutcome(context, outcome, actorId, request, captured.get(outcome.row.typeCode()));
        }
        // 第三阶段回填逐行结果并同步匹配上传任务状态，最后以汇总对账锁定导入任务。
        for (RowOutcome outcome : outcomes) {
            outcome.row.finish(
                    outcome.chosenAction,
                    outcome.targetAssetId,
                    outcome.previousVersionId,
                    outcome.resultStatus,
                    outcome.resultCode,
                    outcome.resultMessage,
                    outcome.resultAssetId,
                    outcome.resultVersionId,
                    outcome.resultFileId,
                    now);
        }
        applyUploadJobConfirmations(outcomes, lockedJobs, now);
        ImportSummary summary = summarize(rows);
        if (summary.total() != job.totalRows() || rows.size() != job.totalRows()) {
            throw new IllegalStateException("导入汇总与输入行数不一致");
        }
        job.confirm(summary, actorId, now);
        importJobs.update(job);
        importJobs.updateRows(rows);
        audit.recordSuccess(
                AuditContext.actor(context.workspaceId(), context.actorId(), request),
                AuditAction.IMPORT_JOB_CONFIRM,
                "ImportJob",
                job.id());
        return new ImportJobDetail(job, rows);
    }

    /** 校验提交的逐行选择：行号存在且不重复、动作非空，且目标字段与动作匹配。 */
    private Map<Integer, ImportRowDecision> validateDecisions(List<ImportRowDecision> decisions, List<ImportRow> rows) {
        Map<Integer, ImportRowDecision> byRowNo = new HashMap<>();
        if (decisions == null) {
            return byRowNo;
        }
        Set<Integer> validRowNos = new HashSet<>();
        for (ImportRow row : rows) {
            validRowNos.add(row.rowNo());
        }
        for (ImportRowDecision decision : decisions) {
            if (decision == null) {
                throw new ApplicationExceptions.BadRequest("逐行确认选择不能为空");
            }
            if (!validRowNos.contains(decision.rowNo())) {
                throw new ApplicationExceptions.BadRequest("确认选择引用的行号不存在：" + decision.rowNo());
            }
            if (decision.action() == null) {
                throw new ApplicationExceptions.BadRequest("逐行确认动作不能为空");
            }
            if (byRowNo.put(decision.rowNo(), decision) != null) {
                throw new ApplicationExceptions.BadRequest("同一导入行不能重复提交确认选择：" + decision.rowNo());
            }
            if ((decision.action() == ConfirmAction.CREATE_ASSET || decision.action() == ConfirmAction.SKIP)
                    && decision.assetId() != null) {
                throw new ApplicationExceptions.BadRequest("新建资产或跳过动作不能指定目标资产");
            }
            if (decision.action() != ConfirmAction.APPEND_VERSION && decision.previousVersionId() != null) {
                throw new ApplicationExceptions.BadRequest("只有追加版本动作可以指定前序版本");
            }
        }
        return byRowNo;
    }

    /** 解析某行的最终动作、目标资产与前序版本；未提交选择时沿用预览建议。 */
    private ResolvedDecision resolve(ImportRow row, ImportRowDecision decision) {
        if (decision != null) {
            ConfirmAction action = decision.action();
            UUID target = null;
            if (action == ConfirmAction.LINK_EXISTING || action == ConfirmAction.APPEND_VERSION) {
                target = decision.assetId() != null ? decision.assetId() : row.suggestedAssetId();
            }
            UUID previous = action == ConfirmAction.APPEND_VERSION ? decision.previousVersionId() : null;
            return new ResolvedDecision(action, target, previous);
        }
        ConfirmAction action = row.suggestedAction();
        UUID target = null;
        if (action == ConfirmAction.LINK_EXISTING || action == ConfirmAction.APPEND_VERSION) {
            target = row.suggestedAssetId();
        }
        return new ResolvedDecision(action, target, null);
    }

    /** 已确认任务的重复请求必须与首次选择一致，否则返回冲突。 */
    private void verifyConfirmedSelection(List<ImportRow> rows, Map<Integer, ResolvedDecision> resolvedByRow) {
        for (ImportRow row : rows) {
            ResolvedDecision resolved = resolvedByRow.get(row.rowNo());
            if (!Objects.equals(row.chosenAction(), resolved.action())) {
                throw new ApplicationExceptions.Conflict(ErrorMessages.IMPORT_CONFIRM_CONFLICT);
            }
            if (resolved.action() == ConfirmAction.LINK_EXISTING || resolved.action() == ConfirmAction.APPEND_VERSION) {
                if (!Objects.equals(row.targetAssetId(), resolved.targetAssetId())) {
                    throw new ApplicationExceptions.Conflict(ErrorMessages.IMPORT_CONFIRM_CONFLICT);
                }
            }
            if (resolved.action() == ConfirmAction.APPEND_VERSION
                    && !Objects.equals(row.previousVersionId(), resolved.previousVersionId())) {
                throw new ApplicationExceptions.Conflict(ErrorMessages.IMPORT_CONFIRM_CONFLICT);
            }
        }
    }

    /** 按固定顺序锁定本次确认会改动的上传任务，避免与手工确认或取消并发冲突。 */
    private Map<UUID, UploadJob> lockUploadJobs(
            WorkspaceContext context, List<ImportRow> rows, Map<Integer, ResolvedDecision> resolvedByRow) {
        Set<UUID> jobIds = rows.stream()
                .filter(row -> {
                    ResolvedDecision resolved = resolvedByRow.get(row.rowNo());
                    if (resolved.action() == null || row.uploadJobId() == null) {
                        return false;
                    }
                    if (resolved.action() == ConfirmAction.SKIP) {
                        return true;
                    }
                    return row.suggestedResult() != ImportSuggestion.FAILED;
                })
                .map(ImportRow::uploadJobId)
                .collect(java.util.stream.Collectors.toSet());
        return uploadJobs.lockByIds(context.workspaceId(), jobIds).stream()
                .collect(java.util.stream.Collectors.toMap(UploadJob::id, job -> job));
    }

    /** 在写入前完成逐行校验并预计算结果与目标对象，避免行级业务错误中断整个确认事务。 */
    private RowOutcome planOutcome(
            WorkspaceContext context,
            ImportRow row,
            ResolvedDecision resolved,
            Map<UUID, UploadJob> lockedJobs,
            UUID restrictedActor,
            UUID restrictedWriter) {
        ConfirmAction action = resolved.action();
        UUID target = resolved.targetAssetId();
        UUID previous = resolved.previousVersionId();
        if (action == ConfirmAction.SKIP) {
            return RowOutcome.skipped(row);
        }
        if (action == null || row.suggestedResult() == ImportSuggestion.FAILED) {
            String code = row.validationCode().isBlank() ? "ROW_INVALID" : row.validationCode();
            String message = row.validationMessage().isBlank() ? "导入行校验未通过，不能写入" : row.validationMessage();
            return RowOutcome.failed(row, action, target, previous, code, message);
        }
        if (row.uploadJobId() == null || row.fileObjectId() == null) {
            return RowOutcome.failed(row, action, target, previous, "FILE_NOT_FOUND", "匹配的上传任务或文件不存在");
        }
        UploadJob uploadJob = lockedJobs.get(row.uploadJobId());
        if (uploadJob == null) {
            return RowOutcome.failed(row, action, target, previous, "FILE_NOT_FOUND", "匹配的上传任务不存在");
        }
        if (uploadJob.status() != UploadJobStatus.READY_FOR_CONFIRM && uploadJob.status() != UploadJobStatus.IMPORTED) {
            return RowOutcome.failed(
                    row, action, target, previous, "FILE_NOT_READY", "上传任务当前状态不可导入：" + uploadJob.status());
        }
        ContentFile file =
                files.findById(context.workspaceId(), row.fileObjectId()).orElse(null);
        if (file == null) {
            return RowOutcome.failed(row, action, target, previous, "FILE_NOT_FOUND", "匹配的文件对象不存在");
        }
        if (file.lifecycleStatus() != com.contentaiops.platform.domain.file.FileLifecycleStatus.ACTIVE) {
            return RowOutcome.failed(row, action, target, previous, "FILE_ARCHIVED", "文件已归档或物理清理，禁止导入");
        }
        if (file.securityStatus() == SecurityStatus.INFECTED) {
            return RowOutcome.failed(row, action, target, previous, "FILE_BLOCKED", "文件存在安全风险，禁止导入");
        }
        if (file.securityStatus() == SecurityStatus.SCAN_FAILED) {
            return RowOutcome.failed(row, action, target, previous, "FILE_SCAN_FAILED", "文件安全扫描失败，禁止导入");
        }
        boolean pending = !row.missingEvidence().isEmpty();
        if (action == ConfirmAction.CREATE_ASSET) {
            return RowOutcome.write(
                    row,
                    action,
                    null,
                    null,
                    RowKind.CREATE,
                    pending ? ImportRowResult.PENDING_EVIDENCE : ImportRowResult.CREATED,
                    pending ? "PENDING_EVIDENCE" : "CREATED",
                    pending ? "已创建草稿资产与草稿版本，待补来源或许可证据" : "已创建草稿资产与草稿版本",
                    file.id());
        }
        if (target == null) {
            return RowOutcome.failed(row, action, null, previous, "ASSET_REQUIRED", "关联资产或追加版本时必须选择草稿资产");
        }
        Asset asset = assets.findById(context.workspaceId(), target).orElse(null);
        if (asset == null
                || (restrictedWriter != null && !assets.isOwnedBy(context.workspaceId(), target, context.actorId()))) {
            return RowOutcome.failed(row, action, target, previous, "ASSET_NOT_FOUND", "目标资产不存在");
        }
        if (asset.status() != AssetStatus.DRAFT) {
            return RowOutcome.failed(row, action, target, previous, "ASSET_NOT_DRAFT", "仅草稿资产可以关联文件或追加版本");
        }
        if (action == ConfirmAction.APPEND_VERSION && restrictedWriter != null) {
            AssetFile existingAttachment =
                    attachments.find(context.workspaceId(), target, file.id()).orElse(null);
            if (existingAttachment != null && !existingAttachment.createdBy().equals(context.actorId())) {
                return RowOutcome.failed(row, action, target, previous, "ATTACHMENT_FORBIDDEN", "只能将本人提交的文件登记为新版本");
            }
        }
        if (action == ConfirmAction.APPEND_VERSION && previous != null) {
            AssetVersion version =
                    versions.find(context.workspaceId(), target, previous).orElse(null);
            if (version == null
                    || (restrictedActor != null
                            && !version.createdBy().equals(context.actorId())
                            && !context.actorId().equals(version.reviewerId()))) {
                return RowOutcome.failed(
                        row, action, target, previous, "PREVIOUS_VERSION_NOT_FOUND", "前序版本不存在或不属于目标资产");
            }
        }
        if (action == ConfirmAction.LINK_EXISTING) {
            return RowOutcome.write(
                    row, action, target, null, RowKind.LINK, ImportRowResult.LINKED, "LINKED", "已关联到已有草稿资产", file.id());
        }
        return RowOutcome.write(
                row,
                action,
                target,
                previous,
                RowKind.APPEND,
                pending ? ImportRowResult.PENDING_EVIDENCE : ImportRowResult.APPENDED,
                pending ? "PENDING_EVIDENCE" : "APPENDED",
                pending ? "已追加草稿版本，待补来源或许可证据" : "已追加草稿版本",
                file.id());
    }

    /** 执行单行写入：新建资产并建版本、追加版本或仅关联文件；写入使用行级确定性幂等键。 */
    private void executeOutcome(
            WorkspaceContext context, RowOutcome outcome, UUID actorId, RequestMetadata request, Long epoch) {
        if (outcome.kind == null || outcome.kind == RowKind.SKIP) {
            return;
        }
        ImportRow row = outcome.row;
        UUID fileId = row.fileObjectId();
        UUID workspace = context.workspaceId();
        switch (outcome.kind) {
            case CREATE -> {
                Asset asset = assetService.create(workspace, row.title(), actorId, request);
                fileService.attachExistingFile(workspace, asset.id(), fileId, actorId, request);
                AssetVersion version = versionService.create(
                        workspace,
                        asset.id(),
                        rowRequestKey(row),
                        null,
                        contentOf(row, fileId, epoch),
                        actorId,
                        request);
                outcome.resultAssetId = asset.id();
                outcome.resultVersionId = version.id();
            }
            case APPEND -> {
                fileService.attachExistingFile(workspace, outcome.targetAssetId, fileId, actorId, request);
                AssetVersion version = versionService.create(
                        workspace,
                        outcome.targetAssetId,
                        rowRequestKey(row),
                        outcome.previousVersionId,
                        contentOf(row, fileId, epoch),
                        actorId,
                        request);
                outcome.resultAssetId = outcome.targetAssetId;
                outcome.resultVersionId = version.id();
            }
            case LINK -> {
                fileService.attachExistingFile(workspace, outcome.targetAssetId, fileId, actorId, request);
                outcome.resultAssetId = outcome.targetAssetId;
            }
            default -> {
                // 其他动作已在规划阶段处理。
            }
        }
        outcome.resultFileId = fileId;
    }

    /** 将成功写入或跳过的行同步到匹配上传任务：待确认任务置为已登记或已取消，已登记任务保持不变。 */
    private void applyUploadJobConfirmations(
            List<RowOutcome> outcomes, Map<UUID, UploadJob> lockedJobs, OffsetDateTime now) {
        Map<UUID, UploadJob> updated = new LinkedHashMap<>();
        for (RowOutcome outcome : outcomes) {
            if (outcome.resultStatus == ImportRowResult.FAILED || outcome.kind == null) {
                continue;
            }
            UploadJob job = lockedJobs.get(outcome.row.uploadJobId());
            if (job == null || job.status() != UploadJobStatus.READY_FOR_CONFIRM) {
                continue;
            }
            ConfirmAction action =
                    switch (outcome.kind) {
                        case CREATE -> ConfirmAction.CREATE_ASSET;
                        case APPEND -> ConfirmAction.APPEND_VERSION;
                        case LINK -> ConfirmAction.LINK_EXISTING;
                        case SKIP -> ConfirmAction.SKIP;
                    };
            UUID assetId = outcome.kind == RowKind.SKIP ? null : outcome.resultAssetId;
            UUID versionId = outcome.kind == RowKind.APPEND ? outcome.resultVersionId : null;
            job.confirm(action, assetId, versionId, now);
            updated.put(job.id(), job);
        }
        for (UploadJob job : updated.values()) {
            uploadJobs.update(job);
        }
    }

    /** 按结果状态汇总逐行计数，确保各类之和等于输入行数。 */
    private ImportSummary summarize(List<ImportRow> rows) {
        int created = 0;
        int appended = 0;
        int linked = 0;
        int skipped = 0;
        int pending = 0;
        int failed = 0;
        for (ImportRow row : rows) {
            switch (row.resultStatus()) {
                case CREATED -> created++;
                case APPENDED -> appended++;
                case LINKED -> linked++;
                case SKIPPED -> skipped++;
                case PENDING_EVIDENCE -> pending++;
                case FAILED -> failed++;
                case PENDING -> throw new IllegalStateException("导入确认后仍存在待确认行：" + row.rowNo());
            }
        }
        return new ImportSummary(created, appended, linked, skipped, pending, failed);
    }

    /** 同批次共用类型目录，按大小写敏感编码匹配。 */
    private Map<String, com.contentaiops.platform.domain.asset.ContentTypeRule> typeRules(UUID workspaceId) {
        return workspaces.contentTypes(workspaceId).stream()
                .collect(java.util.stream.Collectors.toMap(rule -> rule.code(), rule -> rule));
    }

    /** 构造写入版本的不可变内容：行标题、类型、标签与来源许可声明，文件固定为当前匹配文件。 */
    private VersionContent contentOf(ImportRow row, UUID fileId, Long epoch) {
        SourceLicense license = new SourceLicense(
                "",
                row.sourceLabel(),
                "",
                "",
                null,
                row.licenseRef(),
                "",
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of(),
                row.validFrom(),
                row.validUntil());
        return new VersionContent(
                row.title(),
                row.typeCode(),
                new LinkedHashSet<>(row.tags()),
                List.of(fileId),
                license,
                null,
                ImportRowPlanner.businessFields(row.rawData()),
                null,
                null,
                null,
                epoch);
    }

    /** 由导入行 ID 生成确定性幂等键，防止重试产生第二个资产版本。 */
    private UUID rowRequestKey(ImportRow row) {
        return UUID.nameUUIDFromBytes(("import-row:" + row.id()).getBytes(StandardCharsets.UTF_8));
    }

    /** 查询工作空间并解析其业务时区，缺失或非法时回退 UTC。 */
    private ZoneId resolveZone(UUID workspaceId) {
        try {
            return workspaces
                    .findById(workspaceId)
                    .map(Workspace::timezone)
                    .filter(timezone -> timezone != null && !timezone.isBlank())
                    .map(ZoneId::of)
                    .orElse(ZoneOffset.UTC);
        } catch (DateTimeException exception) {
            return ZoneOffset.UTC;
        }
    }

    /** 按单文件上限读取上传流并返回字节内容。 */
    private byte[] readAll(InputStream input) {
        long limit = filePolicy.maxFileSizeBytes();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[COPY_BUFFER_SIZE];
        long total = 0;
        try {
            int read;
            while ((read = input.read(buffer)) != -1) {
                total += read;
                if (total > limit) {
                    throw new ApplicationExceptions.BadRequest(ErrorMessages.fileTooLarge(limit));
                }
                output.write(buffer, 0, read);
            }
        } catch (IOException exception) {
            throw new ApplicationExceptions.StorageFailure(ErrorMessages.FILE_READ_FAILED, exception);
        }
        return output.toByteArray();
    }

    /** 计算文件内容 SHA-256 十六进制摘要。 */
    private String sha256(byte[] content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(content));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("当前 Java 运行时不支持 SHA-256", exception);
        }
    }

    /** 查询导入任务并校验受派范围成员只能读取本人创建的导入。 */
    private ImportJob requireVisible(WorkspaceContext context, UUID importJobId) {
        ImportJob job = importJobs
                .findById(context.workspaceId(), importJobId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.IMPORT_JOB_NOT_FOUND));
        if (ContentScope.restrictedReader(context, WorkspacePermission.FILE_WRITE) != null
                && !job.createdBy().equals(context.actorId())) {
            throw new ApplicationExceptions.NotFound(ErrorMessages.IMPORT_JOB_NOT_FOUND);
        }
        return job;
    }

    private record ResolvedDecision(ConfirmAction action, UUID targetAssetId, UUID previousVersionId) {}

    private enum RowKind {
        SKIP,
        CREATE,
        APPEND,
        LINK
    }

    /** 单行确认计划与结果，写入阶段补充结果资产和版本 ID。 */
    private static final class RowOutcome {
        private final ImportRow row;
        private final ConfirmAction chosenAction;
        private final UUID targetAssetId;
        private final UUID previousVersionId;
        private final RowKind kind;
        private final ImportRowResult resultStatus;
        private final String resultCode;
        private final String resultMessage;
        private UUID resultAssetId;
        private UUID resultVersionId;
        private UUID resultFileId;

        /** 创建单行确认计划。 */
        private RowOutcome(
                ImportRow row,
                ConfirmAction chosenAction,
                UUID targetAssetId,
                UUID previousVersionId,
                RowKind kind,
                ImportRowResult resultStatus,
                String resultCode,
                String resultMessage,
                UUID resultFileId) {
            this.row = row;
            this.chosenAction = chosenAction;
            this.targetAssetId = targetAssetId;
            this.previousVersionId = previousVersionId;
            this.kind = kind;
            this.resultStatus = resultStatus;
            this.resultCode = resultCode;
            this.resultMessage = resultMessage;
            this.resultFileId = resultFileId;
        }

        /** 构造用户跳过的结果。 */
        private static RowOutcome skipped(ImportRow row) {
            return new RowOutcome(
                    row,
                    ConfirmAction.SKIP,
                    null,
                    null,
                    RowKind.SKIP,
                    ImportRowResult.SKIPPED,
                    "SKIPPED",
                    "已按用户选择跳过",
                    null);
        }

        /** 构造行级失败结果，保留动作与目标以便重复确认一致性校验。 */
        private static RowOutcome failed(
                ImportRow row,
                ConfirmAction chosenAction,
                UUID targetAssetId,
                UUID previousVersionId,
                String code,
                String message) {
            return new RowOutcome(
                    row,
                    chosenAction,
                    targetAssetId,
                    previousVersionId,
                    null,
                    ImportRowResult.FAILED,
                    code,
                    message,
                    null);
        }

        /** 构造等待写入的草稿或关联结果。 */
        private static RowOutcome write(
                ImportRow row,
                ConfirmAction chosenAction,
                UUID targetAssetId,
                UUID previousVersionId,
                RowKind kind,
                ImportRowResult resultStatus,
                String code,
                String message,
                UUID resultFileId) {
            return new RowOutcome(
                    row,
                    chosenAction,
                    targetAssetId,
                    previousVersionId,
                    kind,
                    resultStatus,
                    code,
                    message,
                    resultFileId);
        }
    }
}
