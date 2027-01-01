package com.contentaiops.platform.importing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.contentaiops.platform.application.asset.AssetApplicationService;
import com.contentaiops.platform.application.asset.AssetVersionApplicationService;
import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.file.AssetFileApplicationService;
import com.contentaiops.platform.application.file.FileUploadCommand;
import com.contentaiops.platform.application.file.FileUploadPolicy;
import com.contentaiops.platform.application.importing.ImportApplicationService;
import com.contentaiops.platform.application.importing.ImportCsvParser;
import com.contentaiops.platform.application.importing.ImportJobDetail;
import com.contentaiops.platform.application.importing.ImportPolicy;
import com.contentaiops.platform.application.importing.ImportRowDecision;
import com.contentaiops.platform.application.importing.ImportRowPlanner;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.application.port.out.asset.AssetVersionRepository;
import com.contentaiops.platform.application.port.out.file.AssetFileRepository;
import com.contentaiops.platform.application.port.out.file.ContentFileRepository;
import com.contentaiops.platform.application.port.out.importing.ImportJobRepository;
import com.contentaiops.platform.application.port.out.upload.UploadJobRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.application.workspace.WorkspaceContext;
import com.contentaiops.platform.domain.asset.Asset;
import com.contentaiops.platform.domain.asset.AssetVersion;
import com.contentaiops.platform.domain.asset.VersionContent;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.file.AssetFile;
import com.contentaiops.platform.domain.file.ContentFile;
import com.contentaiops.platform.domain.file.ContentProcessingStatus;
import com.contentaiops.platform.domain.file.SecurityStatus;
import com.contentaiops.platform.domain.file.UploadStatus;
import com.contentaiops.platform.domain.importing.ImportCandidate;
import com.contentaiops.platform.domain.importing.ImportCandidateReason;
import com.contentaiops.platform.domain.importing.ImportJob;
import com.contentaiops.platform.domain.importing.ImportJobStatus;
import com.contentaiops.platform.domain.importing.ImportRow;
import com.contentaiops.platform.domain.importing.ImportRowResult;
import com.contentaiops.platform.domain.importing.ImportSummary;
import com.contentaiops.platform.domain.upload.ConfirmAction;
import com.contentaiops.platform.domain.upload.UploadBatch;
import com.contentaiops.platform.domain.upload.UploadJob;
import com.contentaiops.platform.domain.upload.UploadJobStatus;
import com.contentaiops.platform.domain.workspace.MembershipStatus;
import com.contentaiops.platform.domain.workspace.Workspace;
import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ImportApplicationServiceTest {
    /** 保留亚微秒尾数，确保预览和确认的首次响应可按数据库精度重放。 */
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T00:00:00.123456789Z"), ZoneOffset.UTC);

    private static final RequestMetadata REQUEST = new RequestMetadata("request-1", "trace-1");
    private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);
    private static final String HEADER =
            "external_key,title,type_code,file_key,scenario_code,tags,source_label,license_ref,valid_from,valid_to\n";

    @Mock
    private ImportJobRepository importJobs;

    @Mock
    private UploadJobRepository uploadJobs;

    @Mock
    private AssetRepository assets;

    @Mock
    private AssetVersionRepository versions;

    @Mock
    private ContentFileRepository files;

    @Mock
    private AssetFileRepository attachments;

    @Mock
    private WorkspaceRepository workspaces;

    @Mock
    private WorkspaceAccessService access;

    @Mock
    private AuditService audit;

    @Mock
    private AssetApplicationService assetService;

    @Mock
    private AssetVersionApplicationService versionService;

    @Mock
    private AssetFileApplicationService fileService;

    private ImportApplicationService service;
    private final UUID workspaceId = UUID.randomUUID();
    private final UUID batchId = UUID.randomUUID();
    private final UUID actorId = UUID.randomUUID();
    private final WorkspaceContext operatorContext = new WorkspaceContext(
            workspaceId,
            actorId,
            new WorkspaceMembership(
                    workspaceId, actorId, "actor", "Actor", WorkspaceRole.OPERATOR, MembershipStatus.ACTIVE));
    private final List<AssetVersion> createdVersions = new ArrayList<>();

    @BeforeEach
    void setUp() {
        service = new ImportApplicationService(
                importJobs,
                uploadJobs,
                assets,
                versions,
                files,
                attachments,
                workspaces,
                access,
                audit,
                assetService,
                versionService,
                fileService,
                new ImportCsvParser(),
                new ImportRowPlanner(),
                new ImportPolicy(100),
                new FileUploadPolicy(4096),
                CLOCK,
                org.mockito.Mockito.mock(com.contentaiops.platform.application.command.CommandIdempotencyService.class),
                org.mockito.Mockito.mock(com.contentaiops.platform.application.extension.IndustryQuality.class),
                org.mockito.Mockito.mock(com.contentaiops.platform.application.extension.CoverageExtensions.class),
                org.mockito.Mockito.mock(
                        com.contentaiops.platform.application.port.out.extension.QualityRepository.class));
    }

    @Test
    void createsPreviewFromCsvWithMappingMatchedFilesAndAudit() {
        when(access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, REQUEST))
                .thenReturn(operatorContext);
        UploadBatch batch = UploadBatch.create(workspaceId, actorId, NOW);
        String batchText = batch.id().toString();
        when(uploadJobs.findBatch(workspaceId, batch.id())).thenReturn(Optional.of(batch));
        when(workspaces.findById(workspaceId))
                .thenReturn(Optional.of(new Workspace(workspaceId, "导入空间", "Asia/Shanghai", NOW)));
        UUID fileId = UUID.randomUUID();
        UploadJob job = readyJob("manual.pdf", fileId, "a".repeat(64), NOW);
        ContentFile file = file(fileId, SHA("a"));
        when(uploadJobs.listByBatch(workspaceId, batch.id(), null)).thenReturn(List.of(job));
        when(files.findById(workspaceId, fileId)).thenReturn(Optional.of(file));
        when(assets.findCandidatesByFile(workspaceId, fileId, null)).thenReturn(List.of());
        when(assets.findCandidatesByTitle(workspaceId, "产品使用手册", null)).thenReturn(List.of());
        when(importJobs.create(any(ImportJob.class))).thenAnswer(invocation -> invocation.getArgument(0));

        byte[] csv = (HEADER
                        + "IMP-001,产品使用手册,guide,manual.pdf,internal,\"topic.a;topic.b\",自制,LIC-001,2027-04-01,2027-04-30\n")
                .getBytes(StandardCharsets.UTF_8);
        ImportJobDetail detail =
                service.create(workspaceId, batch.id(), command("import.csv", csv), null, actorId, REQUEST);

        assertEquals(ImportJobStatus.PREVIEW, detail.job().status());
        assertEquals(NOW.withNano(123456000), detail.job().createdAt());
        assertEquals(detail.job().createdAt(), detail.rows().get(0).createdAt());
        assertEquals(1, detail.job().totalRows());
        assertEquals(0, detail.job().summary().total());
        assertEquals("title", detail.job().mapping().get("title"));
        assertEquals(1, detail.rows().size());
        ImportRow row = detail.rows().get(0);
        assertEquals(ImportRowResult.PENDING, row.resultStatus());
        assertEquals(job.id(), row.uploadJobId());
        assertEquals(OffsetDateTime.parse("2027-03-31T16:00:00Z"), row.validFrom());
        assertEquals(batchText, detail.job().batchId().toString());
        verify(importJobs).create(any(ImportJob.class));
        verify(importJobs).createRows(List.of(row));
        verify(audit)
                .recordSuccess(
                        any(AuditContext.class),
                        eq(AuditAction.IMPORT_JOB_CREATE),
                        eq("ImportJob"),
                        eq(detail.job().id()));
    }

    @Test
    void createRejectsNonCsvMissingBatchAndOversizedInput() {
        when(access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, REQUEST))
                .thenReturn(operatorContext);
        UploadBatch batch = UploadBatch.create(workspaceId, actorId, NOW);
        when(uploadJobs.findBatch(workspaceId, batch.id())).thenReturn(Optional.of(batch));

        assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> service.create(
                        workspaceId,
                        null,
                        command("import.csv", "a,b\n".getBytes(StandardCharsets.UTF_8)),
                        null,
                        actorId,
                        REQUEST));
        assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> service.create(
                        workspaceId,
                        batch.id(),
                        command("import.txt", "a,b\n".getBytes(StandardCharsets.UTF_8)),
                        null,
                        actorId,
                        REQUEST));
        assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> service.create(
                        workspaceId, batch.id(), command("import.csv", new byte[5000]), null, actorId, REQUEST));
        verifyNoInteractions(importJobs);
    }

    @Test
    void confirmCreatesAssetsLinksAppendsAndUpdatesUploadJobs() {
        stubContext();
        UUID createFileId = UUID.randomUUID();
        UUID linkFileId = UUID.randomUUID();
        UUID appendFileId = UUID.randomUUID();
        UploadJob createJob = readyJob("new.pdf", createFileId, "a".repeat(64), NOW);
        UploadJob linkJob = readyJob("dup.pdf", linkFileId, "b".repeat(64), NOW);
        UploadJob appendJob = readyJob("append.pdf", appendFileId, "c".repeat(64), NOW);
        UUID linkAssetId = UUID.randomUUID();
        UUID appendAssetId = UUID.randomUUID();
        Asset linkAsset = Asset.create(workspaceId, "已有资产A", NOW);
        stubsForAssets(linkAssetId, linkAsset);
        Asset appendAsset = Asset.create(workspaceId, "已有资产", NOW);
        stubsForAssets(appendAssetId, appendAsset);
        ContentFile createFile = file(createFileId, SHA("a"));
        ContentFile linkFile = file(linkFileId, SHA("b"));
        ContentFile appendFile = file(appendFileId, SHA("c"));
        when(files.findById(workspaceId, createFileId)).thenReturn(Optional.of(createFile));
        when(files.findById(workspaceId, linkFileId)).thenReturn(Optional.of(linkFile));
        when(files.findById(workspaceId, appendFileId)).thenReturn(Optional.of(appendFile));
        when(uploadJobs.lockByIds(workspaceId, java.util.Set.of(createJob.id(), linkJob.id(), appendJob.id())))
                .thenReturn(List.of(createJob, linkJob, appendJob));
        Lookup lookup = new Lookup()
                .file(createFileId, createFile)
                .file(linkFileId, linkFile)
                .file(appendFileId, appendFile)
                .byFile(
                        linkFileId,
                        List.of(new ImportCandidate(
                                linkAssetId, "已有资产A", "DRAFT", ImportCandidateReason.DUPLICATE_CONTENT)))
                .title(
                        "已有资产",
                        List.of(new ImportCandidate(appendAssetId, "已有资产", "DRAFT", ImportCandidateReason.SAME_TITLE)));
        String csv = HEADER
                + "IMP-001,新资产,guide,new.pdf,internal,t,自制,LIC-001,2027-04-01,2027-04-30\n"
                + "IMP-002,重复关联,guide,dup.pdf,internal,t,自制,LIC-001,2027-04-01,2027-04-30\n"
                + "IMP-003,已有资产,guide,append.pdf,internal,t,自制,LIC-001,2027-04-01,2027-04-30\n";
        ImportJobDetail preview = preview(csv, List.of(createJob, linkJob, appendJob), lookup);
        stubConfirmRepository(preview);
        stubWriteServices();

        ImportJobDetail result = service.confirm(workspaceId, preview.job().id(), null, actorId, REQUEST);

        assertEquals(ImportJobStatus.CONFIRMED, result.job().status());
        ImportSummary summary = result.job().summary();
        assertEquals(NOW.withNano(123456000), result.job().confirmedAt());
        assertEquals(result.job().confirmedAt(), result.rows().get(0).updatedAt());
        assertEquals(3, summary.total());
        assertEquals(1, summary.created());
        assertEquals(1, summary.linked());
        assertEquals(1, summary.appended());
        assertEquals(0, summary.skipped());
        assertEquals(0, summary.pendingEvidence());
        assertEquals(0, summary.failed());
        assertEquals(ImportRowResult.CREATED, result.rows().get(0).resultStatus());
        assertEquals(ImportRowResult.LINKED, result.rows().get(1).resultStatus());
        assertEquals(ImportRowResult.APPENDED, result.rows().get(2).resultStatus());
        assertNotNull(result.rows().get(0).resultAssetId());
        assertNotNull(result.rows().get(0).resultVersionId());
        assertEquals(linkAssetId, result.rows().get(1).resultAssetId());
        assertNull(result.rows().get(1).resultVersionId());
        assertEquals(appendAssetId, result.rows().get(2).resultAssetId());
        assertNotNull(result.rows().get(2).resultVersionId());
        assertEquals(2, createdVersions.size());

        ArgumentCaptor<VersionContent> contents = ArgumentCaptor.forClass(VersionContent.class);
        ArgumentCaptor<UUID> requestKeys = ArgumentCaptor.forClass(UUID.class);
        verify(versionService, times(2))
                .create(
                        eq(workspaceId),
                        any(),
                        requestKeys.capture(),
                        any(),
                        contents.capture(),
                        eq(actorId),
                        eq(REQUEST));
        assertEquals("新资产", contents.getAllValues().get(0).title());
        assertEquals("guide", contents.getAllValues().get(0).typeCode());
        assertEquals(List.of(createFileId), contents.getAllValues().get(0).fileIds());
        assertEquals("自制", contents.getAllValues().get(0).sourceLicense().sourceName());
        assertEquals("LIC-001", contents.getAllValues().get(0).sourceLicense().reference());
        assertEquals(
                UUID.nameUUIDFromBytes(("import-row:" + result.rows().get(0).id()).getBytes(StandardCharsets.UTF_8)),
                requestKeys.getAllValues().get(0));
        verify(fileService, times(3)).attachExistingFile(eq(workspaceId), any(), any(), eq(actorId), eq(REQUEST));
        assertEquals(UploadJobStatus.IMPORTED, createJob.status());
        assertEquals(ConfirmAction.CREATE_ASSET, createJob.confirmAction());
        assertEquals(UploadJobStatus.IMPORTED, linkJob.status());
        assertEquals(ConfirmAction.LINK_EXISTING, linkJob.confirmAction());
        assertEquals(UploadJobStatus.IMPORTED, appendJob.status());
        assertEquals(ConfirmAction.APPEND_VERSION, appendJob.confirmAction());
        verify(uploadJobs, times(3)).update(any(UploadJob.class));
        verify(importJobs).update(preview.job());
        verify(importJobs).updateRows(preview.rows());
        verify(audit)
                .recordSuccess(
                        any(AuditContext.class),
                        eq(AuditAction.IMPORT_JOB_CONFIRM),
                        eq("ImportJob"),
                        eq(preview.job().id()));
    }

    @Test
    void confirmRecordsPendingEvidenceSkippedAndFailedRowsWithoutAborting() {
        stubContext();
        UUID draftFileId = UUID.randomUUID();
        UUID skipFileId = UUID.randomUUID();
        UUID badTargetFileId = UUID.randomUUID();
        UploadJob draftJob = readyJob("draft.pdf", draftFileId, "a".repeat(64), NOW);
        UploadJob skipJob = readyJob("skip.pdf", skipFileId, "b".repeat(64), NOW);
        UploadJob badTargetJob = readyJob("bad-target.pdf", badTargetFileId, "c".repeat(64), NOW);
        ContentFile draftFile = file(draftFileId, SHA("a"));
        ContentFile skipFile = file(skipFileId, SHA("b"));
        ContentFile badTargetFile = file(badTargetFileId, SHA("c"));
        when(files.findById(workspaceId, draftFileId)).thenReturn(Optional.of(draftFile));
        when(files.findById(workspaceId, badTargetFileId)).thenReturn(Optional.of(badTargetFile));
        when(uploadJobs.lockByIds(workspaceId, java.util.Set.of(draftJob.id(), skipJob.id(), badTargetJob.id())))
                .thenReturn(List.of(draftJob, skipJob, badTargetJob));
        when(assets.findById(eq(workspaceId), any(UUID.class))).thenReturn(Optional.empty());
        Lookup lookup = new Lookup()
                .file(draftFileId, draftFile)
                .file(skipFileId, skipFile)
                .file(badTargetFileId, badTargetFile);
        String csv = HEADER
                + "IMP-001,待补证据,guide,draft.pdf,internal,,,,,\n"
                + "IMP-002,跳过文件,guide,skip.pdf,internal,t,s,L,2027-04-01,2027-04-30\n"
                + "IMP-003,缺失文件,guide,ghost.pdf,internal,t,s,L,2027-04-01,2027-04-30\n"
                + "IMP-004,错误目标,guide,bad-target.pdf,internal,t,s,L,2027-04-01,2027-04-30\n";
        ImportJobDetail preview = preview(csv, List.of(draftJob, skipJob, badTargetJob), lookup);
        stubConfirmRepository(preview);
        stubWriteServices();
        UUID missingAssetId = UUID.randomUUID();
        List<ImportRowDecision> decisions = List.of(
                new ImportRowDecision(3, ConfirmAction.SKIP, null, null),
                new ImportRowDecision(5, ConfirmAction.LINK_EXISTING, missingAssetId, null));

        ImportJobDetail result = service.confirm(workspaceId, preview.job().id(), decisions, actorId, REQUEST);

        ImportSummary summary = result.job().summary();
        assertEquals(4, summary.total());
        assertEquals(0, summary.created());
        assertEquals(0, summary.appended());
        assertEquals(0, summary.linked());
        assertEquals(1, summary.skipped());
        assertEquals(1, summary.pendingEvidence());
        assertEquals(2, summary.failed());
        assertEquals(ImportRowResult.PENDING_EVIDENCE, result.rows().get(0).resultStatus());
        assertEquals("PENDING_EVIDENCE", result.rows().get(0).resultCode());
        assertEquals(ImportRowResult.SKIPPED, result.rows().get(1).resultStatus());
        assertEquals("SKIPPED", result.rows().get(1).resultCode());
        assertEquals(ImportRowResult.FAILED, result.rows().get(2).resultStatus());
        assertEquals("FILE_NOT_FOUND", result.rows().get(2).resultCode());
        assertEquals(ImportRowResult.FAILED, result.rows().get(3).resultStatus());
        assertEquals("ASSET_NOT_FOUND", result.rows().get(3).resultCode());
        assertEquals(missingAssetId, result.rows().get(3).targetAssetId());
        verify(assetService, times(1)).create(eq(workspaceId), eq("待补证据"), eq(actorId), eq(REQUEST));
        verify(versionService, times(1)).create(eq(workspaceId), any(), any(), any(), any(), eq(actorId), eq(REQUEST));
        verify(fileService, times(1)).attachExistingFile(eq(workspaceId), any(), any(), eq(actorId), eq(REQUEST));
        assertEquals(UploadJobStatus.IMPORTED, draftJob.status());
        assertEquals(UploadJobStatus.CANCELLED, skipJob.status());
        assertEquals(ConfirmAction.SKIP, skipJob.confirmAction());
        assertEquals(UploadJobStatus.READY_FOR_CONFIRM, badTargetJob.status());
        verify(uploadJobs, times(2)).update(any(UploadJob.class));
    }

    @Test
    void confirmMarksAppendRowFailedWhenExistingAttachmentOwnedByOtherMember() {
        WorkspaceContext producerContext = new WorkspaceContext(
                workspaceId,
                actorId,
                new WorkspaceMembership(
                        workspaceId, actorId, "producer", "Producer", WorkspaceRole.PRODUCER, MembershipStatus.ACTIVE));
        when(access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, REQUEST))
                .thenReturn(producerContext);
        when(access.require(workspaceId, actorId, WorkspacePermission.ASSET_WRITE, REQUEST))
                .thenReturn(producerContext);
        UUID fileId = UUID.randomUUID();
        UploadJob job = readyJob("manual.pdf", fileId, "a".repeat(64), NOW);
        ContentFile file = file(fileId, SHA("a"));
        UUID assetId = UUID.randomUUID();
        Asset existing = Asset.create(workspaceId, "产品手册", NOW);
        Asset draft = Asset.reconstitute(assetId, workspaceId, existing.title(), existing.status(), NOW, NOW, 0L);
        when(assets.findById(workspaceId, assetId)).thenReturn(Optional.of(draft));
        when(assets.isOwnedBy(workspaceId, assetId, actorId)).thenReturn(true);
        when(files.findById(workspaceId, fileId)).thenReturn(Optional.of(file));
        when(attachments.find(workspaceId, assetId, fileId))
                .thenReturn(Optional.of(AssetFile.create(workspaceId, assetId, file, UUID.randomUUID(), NOW)));
        when(uploadJobs.lockByIds(workspaceId, java.util.Set.of(job.id()))).thenReturn(List.of(job));
        Lookup lookup = new Lookup()
                .file(fileId, file)
                .title(
                        "产品手册",
                        List.of(new ImportCandidate(assetId, "产品手册", "DRAFT", ImportCandidateReason.SAME_TITLE)));
        String csv = HEADER + "IMP-001,产品手册,guide,manual.pdf,internal,t,自制,LIC-001,2027-04-01,2027-04-30\n";
        ImportJobDetail preview = preview(csv, List.of(job), lookup);
        stubConfirmRepository(preview);

        ImportJobDetail result = service.confirm(workspaceId, preview.job().id(), null, actorId, REQUEST);

        assertEquals(ImportRowResult.FAILED, result.rows().get(0).resultStatus());
        assertEquals("ATTACHMENT_FORBIDDEN", result.rows().get(0).resultCode());
        assertEquals(1, result.job().summary().failed());
        assertEquals(UploadJobStatus.READY_FOR_CONFIRM, job.status());
        verifyNoInteractions(assetService, versionService, fileService);
    }

    @Test
    void confirmIsIdempotentForSameSelectionAndRejectsDifferentSelection() {
        stubContext();
        UUID fileId = UUID.randomUUID();
        UploadJob job = readyJob("manual.pdf", fileId, "a".repeat(64), NOW);
        ContentFile file = file(fileId, SHA("a"));
        when(files.findById(workspaceId, fileId)).thenReturn(Optional.of(file));
        when(uploadJobs.lockByIds(workspaceId, java.util.Set.of(job.id()))).thenReturn(List.of(job));
        Lookup lookup = new Lookup().file(fileId, file);
        String csv = HEADER + "IMP-001,产品使用手册,guide,manual.pdf,internal,t,s,L,2027-04-01,2027-04-30\n";
        ImportJobDetail preview = preview(csv, List.of(job), lookup);
        stubConfirmRepository(preview);
        stubWriteServices();

        ImportJobDetail first = service.confirm(workspaceId, preview.job().id(), null, actorId, REQUEST);
        ImportJobDetail second = service.confirm(workspaceId, preview.job().id(), null, actorId, REQUEST);

        assertEquals(first.job().summary(), second.job().summary());
        assertEquals(first.rows().get(0).resultAssetId(), second.rows().get(0).resultAssetId());
        verify(assetService, times(1)).create(any(), anyString(), any(), any());
        verify(importJobs, times(1)).update(any(ImportJob.class));
        assertThrows(
                ApplicationExceptions.Conflict.class,
                () -> service.confirm(
                        workspaceId,
                        preview.job().id(),
                        List.of(new ImportRowDecision(2, ConfirmAction.SKIP, null, null)),
                        actorId,
                        REQUEST));
        verify(assetService, times(1)).create(any(), anyString(), any(), any());
    }

    @Test
    void confirmRejectsInvalidDecisionPayloadBeforeWriting() {
        when(access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, REQUEST))
                .thenReturn(operatorContext);
        UUID fileId = UUID.randomUUID();
        UploadJob job = readyJob("manual.pdf", fileId, "a".repeat(64), NOW);
        ContentFile file = file(fileId, SHA("a"));
        Lookup lookup = new Lookup().file(fileId, file);
        String csv = HEADER + "IMP-001,产品使用手册,guide,manual.pdf,internal,t,s,L,2027-04-01,2027-04-30\n";
        ImportJobDetail preview = preview(csv, List.of(job), lookup);
        when(importJobs.lockById(workspaceId, preview.job().id())).thenReturn(Optional.of(preview.job()));
        when(importJobs.findRows(workspaceId, preview.job().id())).thenReturn(preview.rows());

        assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> service.confirm(
                        workspaceId,
                        preview.job().id(),
                        List.of(new ImportRowDecision(99, ConfirmAction.SKIP, null, null)),
                        actorId,
                        REQUEST));
        assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> service.confirm(
                        workspaceId,
                        preview.job().id(),
                        List.of(
                                new ImportRowDecision(2, ConfirmAction.SKIP, null, null),
                                new ImportRowDecision(2, ConfirmAction.SKIP, null, null)),
                        actorId,
                        REQUEST));
        assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> service.confirm(
                        workspaceId,
                        preview.job().id(),
                        List.of(new ImportRowDecision(2, ConfirmAction.SKIP, UUID.randomUUID(), null)),
                        actorId,
                        REQUEST));
        assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> service.confirm(
                        workspaceId,
                        preview.job().id(),
                        List.of(new ImportRowDecision(2, ConfirmAction.CREATE_ASSET, null, UUID.randomUUID())),
                        actorId,
                        REQUEST));
        verifyNoInteractions(assetService, versionService, fileService);
    }

    @Test
    void confirmRequiresAssetWritePermissionWhenAnyRowWrites() {
        when(access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, REQUEST))
                .thenReturn(operatorContext);
        when(access.require(workspaceId, actorId, WorkspacePermission.ASSET_WRITE, REQUEST))
                .thenThrow(new ApplicationExceptions.Forbidden("缺少内容写入权限"));
        UUID fileId = UUID.randomUUID();
        UploadJob job = readyJob("manual.pdf", fileId, "a".repeat(64), NOW);
        ContentFile file = file(fileId, SHA("a"));
        Lookup lookup = new Lookup().file(fileId, file);
        String csv = HEADER + "IMP-001,产品使用手册,guide,manual.pdf,internal,t,s,L,2027-04-01,2027-04-30\n";
        ImportJobDetail preview = preview(csv, List.of(job), lookup);
        when(importJobs.lockById(workspaceId, preview.job().id())).thenReturn(Optional.of(preview.job()));
        when(importJobs.findRows(workspaceId, preview.job().id())).thenReturn(preview.rows());

        assertThrows(
                ApplicationExceptions.Forbidden.class,
                () -> service.confirm(workspaceId, preview.job().id(), null, actorId, REQUEST));
        verifyNoInteractions(assetService, versionService, fileService);
    }

    private void stubContext() {
        when(access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, REQUEST))
                .thenReturn(operatorContext);
        when(access.require(workspaceId, actorId, WorkspacePermission.ASSET_WRITE, REQUEST))
                .thenReturn(operatorContext);
    }

    private void stubConfirmRepository(ImportJobDetail preview) {
        when(importJobs.lockById(workspaceId, preview.job().id())).thenReturn(Optional.of(preview.job()));
        when(importJobs.findRows(workspaceId, preview.job().id())).thenReturn(preview.rows());
    }

    private void stubWriteServices() {
        when(assetService.create(eq(workspaceId), anyString(), eq(actorId), eq(REQUEST)))
                .thenAnswer(invocation -> Asset.create(workspaceId, invocation.getArgument(1), NOW));
        when(versionService.create(eq(workspaceId), any(), any(), any(), any(), eq(actorId), eq(REQUEST)))
                .thenAnswer(invocation -> {
                    AssetVersion version = AssetVersion.create(
                            workspaceId,
                            invocation.getArgument(1),
                            1,
                            invocation.getArgument(3),
                            invocation.getArgument(2),
                            invocation.getArgument(4),
                            actorId,
                            NOW);
                    createdVersions.add(version);
                    return version;
                });
    }

    private void stubsForAssets(UUID assetId, Asset asset) {
        Asset draft = Asset.reconstitute(assetId, workspaceId, asset.title(), asset.status(), NOW, NOW, 0L);
        when(assets.findById(workspaceId, assetId)).thenReturn(Optional.of(draft));
    }

    private ImportJobDetail preview(String csv, List<UploadJob> jobs, ImportRowPlanner.CandidateLookup lookup) {
        ImportCsvParser.ParsedCsv parsed = new ImportCsvParser().parse(csv.getBytes(StandardCharsets.UTF_8), 100);
        Map<String, String> mapping = new ImportRowPlanner().resolveMapping(parsed.headers(), null);
        ImportJob job = ImportJob.preview(
                workspaceId,
                batchId,
                "import.csv",
                csv.getBytes(StandardCharsets.UTF_8).length,
                SHA(csv),
                parsed.headers(),
                mapping,
                parsed.records().size(),
                actorId,
                NOW);
        List<ImportRow> rows = new ImportRowPlanner()
                .planRows(
                        workspaceId,
                        job.id(),
                        parsed.headers(),
                        parsed.records(),
                        mapping,
                        jobs,
                        ZoneId.of("UTC"),
                        lookup,
                        NOW);
        return new ImportJobDetail(job, rows);
    }

    private FileUploadCommand command(String name, byte[] content) {
        return new FileUploadCommand(name, "text/csv", content.length, new ByteArrayInputStream(content));
    }

    private UploadJob readyJob(String name, UUID fileId, String sha, OffsetDateTime createdAt) {
        return UploadJob.ready(
                workspaceId,
                batchId,
                name,
                "text/plain",
                actorId,
                createdAt,
                fileId,
                5,
                "text/plain",
                "text/plain",
                sha,
                null);
    }

    private ContentFile file(UUID id, String sha) {
        return ContentFile.reconstitute(
                id,
                workspaceId,
                "file.txt",
                5,
                "text/plain",
                sha,
                "obj-" + id,
                UploadStatus.UPLOADED,
                SecurityStatus.NOT_SCANNED,
                ContentProcessingStatus.NOT_STARTED,
                1,
                NOW);
    }

    private String SHA(String content) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static final class Lookup implements ImportRowPlanner.CandidateLookup {
        private final Map<UUID, ContentFile> files = new HashMap<>();
        private final Map<UUID, List<ImportCandidate>> byFile = new HashMap<>();
        private final Map<String, List<ImportCandidate>> byTitle = new HashMap<>();

        Lookup file(UUID id, ContentFile file) {
            files.put(id, file);
            return this;
        }

        Lookup byFile(UUID id, List<ImportCandidate> candidates) {
            byFile.put(id, new ArrayList<>(candidates));
            return this;
        }

        Lookup title(String title, List<ImportCandidate> candidates) {
            byTitle.put(title, new ArrayList<>(candidates));
            return this;
        }

        @Override
        public List<ImportCandidate> byFile(UUID fileId) {
            return byFile.getOrDefault(fileId, List.of());
        }

        @Override
        public List<ImportCandidate> byTitle(String title) {
            return byTitle.getOrDefault(title, List.of());
        }

        @Override
        public ContentFile findFile(UUID fileId) {
            return files.get(fileId);
        }
    }
}
