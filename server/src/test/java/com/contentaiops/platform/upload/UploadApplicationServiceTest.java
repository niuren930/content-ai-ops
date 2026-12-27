package com.contentaiops.platform.upload;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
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
import com.contentaiops.platform.application.file.UploadPolicy;
import com.contentaiops.platform.application.file.UploadPrechecker;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.pagination.PageResult;
import com.contentaiops.platform.application.port.out.file.ContentFileRepository;
import com.contentaiops.platform.application.port.out.file.FileStorage;
import com.contentaiops.platform.application.port.out.processing.OutboxEventRepository;
import com.contentaiops.platform.application.port.out.upload.UploadJobFilter;
import com.contentaiops.platform.application.port.out.upload.UploadJobRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.upload.UploadApplicationService;
import com.contentaiops.platform.application.upload.UploadBatchCancelResult;
import com.contentaiops.platform.application.upload.UploadBatchDetail;
import com.contentaiops.platform.application.upload.UploadJobDetail;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.application.workspace.WorkspaceContext;
import com.contentaiops.platform.domain.asset.Asset;
import com.contentaiops.platform.domain.asset.AssetStatus;
import com.contentaiops.platform.domain.asset.AssetVersion;
import com.contentaiops.platform.domain.asset.SourceLicense;
import com.contentaiops.platform.domain.asset.VersionContent;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.file.ContentFile;
import com.contentaiops.platform.domain.file.ContentProcessingStatus;
import com.contentaiops.platform.domain.file.SecurityStatus;
import com.contentaiops.platform.domain.file.UploadStatus;
import com.contentaiops.platform.domain.processing.OutboxEvent;
import com.contentaiops.platform.domain.upload.ConfirmAction;
import com.contentaiops.platform.domain.upload.DuplicateAsset;
import com.contentaiops.platform.domain.upload.UploadBatch;
import com.contentaiops.platform.domain.upload.UploadJob;
import com.contentaiops.platform.domain.upload.UploadJobStateException;
import com.contentaiops.platform.domain.upload.UploadJobStatus;
import com.contentaiops.platform.domain.workspace.MembershipStatus;
import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@ExtendWith(MockitoExtension.class)
class UploadApplicationServiceTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private static final RequestMetadata REQUEST = new RequestMetadata("request-1", "trace-1");
    private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);
    private static final byte[] HELLO = "hello".getBytes(StandardCharsets.UTF_8);

    @Mock
    private UploadJobRepository uploadJobs;

    @Mock
    private ContentFileRepository files;

    @Mock
    private OutboxEventRepository outbox;

    @Mock
    private WorkspaceRepository workspaces;

    @Mock
    private FileStorage storage;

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

    private UploadApplicationService service;
    private final UUID workspaceId = UUID.randomUUID();
    private final UUID actorId = UUID.randomUUID();
    private final UUID batchId = UUID.randomUUID();
    private final WorkspaceContext operatorContext = context(WorkspaceRole.OPERATOR);
    private final WorkspaceContext producerContext = context(WorkspaceRole.PRODUCER);

    @BeforeEach
    void createService() {
        service = buildService(4096);
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach
    void clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private UploadApplicationService buildService(long quota) {
        return new UploadApplicationService(
                uploadJobs,
                files,
                workspaces,
                access,
                audit,
                assetService,
                versionService,
                fileService,
                CLOCK,
                new com.contentaiops.platform.application.file.FileIntakeService(
                        files,
                        storage,
                        workspaces,
                        new com.contentaiops.platform.application.file.WorkspaceUploadPolicyService(
                                org.mockito.Mockito.mock(
                                        com.contentaiops.platform.application.port.out.file
                                                .WorkspaceUploadPolicyRepository.class),
                                workspaces,
                                access,
                                audit,
                                new FileUploadPolicy(1024),
                                new UploadPolicy(Set.of("pdf", "txt", "png"), quota),
                                new UploadPrechecker()),
                        new UploadPrechecker(),
                        outbox,
                        CLOCK),
                org.mockito.Mockito.mock(
                        com.contentaiops.platform.application.command.CommandIdempotencyService.class));
    }

    private WorkspaceContext context(WorkspaceRole role) {
        return new WorkspaceContext(
                workspaceId,
                actorId,
                new WorkspaceMembership(workspaceId, actorId, "actor", "Actor", role, MembershipStatus.ACTIVE));
    }

    private void stubOperatorUpload() {
        when(access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, REQUEST))
                .thenReturn(operatorContext);
        when(uploadJobs.createBatch(any(UploadBatch.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private FileUploadCommand command(String name, String type, long declaredSize, byte[] content) {
        return new FileUploadCommand(name, type, declaredSize, new ByteArrayInputStream(content));
    }

    private String sha256(byte[] content) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
    }

    private ContentFile storedFile(UUID fileId, SecurityStatus security) {
        return ContentFile.reconstitute(
                fileId,
                workspaceId,
                "note.txt",
                HELLO.length,
                "text/plain",
                "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
                "workspaces/" + workspaceId + "/objects/" + fileId + ".bin",
                UploadStatus.UPLOADED,
                security,
                ContentProcessingStatus.NOT_STARTED,
                1,
                NOW,
                NOW,
                0L);
    }

    private UploadJob readyJob(ContentFile file) {
        return UploadJob.ready(
                workspaceId,
                batchId,
                "note.txt",
                "text/plain",
                actorId,
                NOW,
                file.id(),
                file.sizeBytes(),
                "text/plain",
                "text/plain",
                file.sha256(),
                null);
    }

    private void stubConfirm(UploadJob job, ContentFile file) {
        when(access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, REQUEST))
                .thenReturn(operatorContext);
        when(uploadJobs.lockById(workspaceId, job.id())).thenReturn(Optional.of(job));
        org.mockito.Mockito.lenient()
                .when(uploadJobs.findById(workspaceId, job.id()))
                .thenReturn(Optional.of(job));
        when(files.findById(workspaceId, file.id())).thenReturn(Optional.of(file));
    }

    @Test
    void uploadStoresNewFileAndCreatesReadyJob() throws Exception {
        stubOperatorUpload();
        when(files.findBySha256(eq(workspaceId), anyString())).thenReturn(Optional.empty());
        when(files.sumStoredBytes(workspaceId)).thenReturn(0L);
        when(storage.open(anyString())).thenAnswer(invocation -> new ByteArrayInputStream(HELLO));
        when(files.createOrGet(any(ContentFile.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(uploadJobs.create(any(UploadJob.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(files.findById(eq(workspaceId), any(UUID.class))).thenReturn(Optional.empty());

        UploadJobDetail detail = service.upload(
                workspaceId, null, command("note.txt", "text/plain", HELLO.length, HELLO), actorId, REQUEST);

        UploadJob job = detail.job();
        assertEquals(UploadJobStatus.READY_FOR_CONFIRM, job.status());
        assertEquals("text/plain", job.mimeType());
        assertEquals("text/plain", job.detectedMimeType());
        assertEquals(sha256(HELLO), job.sha256());
        assertEquals(HELLO.length, job.sizeBytes());
        assertNotNull(job.batchId());
        assertNotNull(job.fileObjectId());
        assertNull(job.duplicateFileId());
        // 兼容入口先锁空间再锁批次，公共存储在落盘前再次复核同一空间锁。
        verify(workspaces, org.mockito.Mockito.times(2)).lockQualification(workspaceId);
        verify(storage).put(anyString(), any(Path.class));
        verify(outbox).append(any(OutboxEvent.class));
        verify(audit)
                .recordSuccess(
                        any(AuditContext.class), eq(AuditAction.UPLOAD_JOB_CREATE), eq("UploadJob"), eq(job.id()));
    }

    @Test
    void uploadRejectsUnsupportedExtensionWithoutWritingStorage() {
        stubOperatorUpload();

        UploadJobDetail detail = service.upload(
                workspaceId,
                null,
                command("tool.exe", "application/octet-stream", 2, new byte[] {0x4D, 0x5A}),
                actorId,
                REQUEST);

        assertEquals(UploadJobStatus.FAILED, detail.job().status());
        assertEquals("UNSUPPORTED_EXTENSION", detail.job().failureCode());
        assertTrue(detail.job().failureReason().contains("exe"));
        assertEquals(0, detail.job().sizeBytes());
        verifyNoInteractions(storage);
        verify(files, never()).createOrGet(any());
        verify(uploadJobs).create(any(UploadJob.class));
    }

    @Test
    void uploadRejectsOversizedDeclaredFileAndEmptyFile() {
        stubOperatorUpload();
        UploadJobDetail oversized = service.upload(
                workspaceId, null, command("big.txt", "text/plain", 2048, new byte[] {1, 2, 3}), actorId, REQUEST);
        assertEquals(UploadJobStatus.FAILED, oversized.job().status());
        assertEquals("FILE_TOO_LARGE", oversized.job().failureCode());
        verifyNoInteractions(storage);

        UploadJobDetail empty =
                service.upload(workspaceId, null, command("empty.txt", "text/plain", 0, new byte[0]), actorId, REQUEST);
        assertEquals("EMPTY_FILE", empty.job().failureCode());
        verifyNoInteractions(storage);
    }

    @Test
    void uploadRejectsWhenWorkspaceQuotaExceeded() {
        service = buildService(4);
        stubOperatorUpload();
        when(files.findBySha256(eq(workspaceId), anyString())).thenReturn(Optional.empty());
        when(files.sumStoredBytes(workspaceId)).thenReturn(0L);

        UploadJobDetail detail = service.upload(
                workspaceId, null, command("note.txt", "text/plain", HELLO.length, HELLO), actorId, REQUEST);

        assertEquals(UploadJobStatus.FAILED, detail.job().status());
        assertEquals("WORKSPACE_QUOTA_EXCEEDED", detail.job().failureCode());
        assertTrue(detail.job().failureReason().contains("配额"));
        verifyNoInteractions(storage);
        verify(files, never()).createOrGet(any());
    }

    @Test
    void uploadQuarantinesEncryptedPdfAndDeclaredTypeMismatch() {
        stubOperatorUpload();
        byte[] encrypted = "%PDF-1.7\n/Encrypt 1 0 R".getBytes(StandardCharsets.US_ASCII);
        UploadJobDetail pdf = service.upload(
                workspaceId,
                null,
                command("secret.pdf", "application/pdf", encrypted.length, encrypted),
                actorId,
                REQUEST);
        assertEquals(UploadJobStatus.QUARANTINED, pdf.job().status());
        assertEquals("ENCRYPTED_FILE", pdf.job().failureCode());
        assertEquals("application/pdf", pdf.job().detectedMimeType());
        verifyNoInteractions(storage);

        UploadJobDetail mismatch = service.upload(
                workspaceId, null, command("note.txt", "application/pdf", HELLO.length, HELLO), actorId, REQUEST);
        assertEquals(UploadJobStatus.QUARANTINED, mismatch.job().status());
        assertEquals("MIME_MISMATCH", mismatch.job().failureCode());
        verifyNoInteractions(storage);
    }

    @Test
    void uploadReusesDuplicateFileObjectAndExposesCandidateAssets() throws Exception {
        stubOperatorUpload();
        UUID existingFileId = UUID.randomUUID();
        ContentFile existing = storedFile(existingFileId, SecurityStatus.CLEAN);
        when(files.findBySha256(workspaceId, sha256(HELLO))).thenReturn(Optional.of(existing));
        when(storage.exists(existing.objectKey())).thenReturn(true);
        when(storage.open(existing.objectKey())).thenAnswer(invocation -> new ByteArrayInputStream(HELLO));
        when(files.findById(workspaceId, existingFileId)).thenReturn(Optional.of(existing));
        UUID linkedAssetId = UUID.randomUUID();
        when(uploadJobs.findLinkedAssets(workspaceId, existingFileId, null))
                .thenReturn(List.of(new DuplicateAsset(linkedAssetId, "已有指南", "DRAFT")));
        when(uploadJobs.create(any(UploadJob.class))).thenAnswer(invocation -> invocation.getArgument(0));

        UploadJobDetail detail = service.upload(
                workspaceId, null, command("copy.txt", "text/plain", HELLO.length, HELLO), actorId, REQUEST);

        assertEquals(UploadJobStatus.READY_FOR_CONFIRM, detail.job().status());
        assertEquals(existingFileId, detail.job().fileObjectId());
        assertEquals(existingFileId, detail.job().duplicateFileId());
        assertEquals(1, detail.duplicateAssets().size());
        assertEquals(linkedAssetId, detail.duplicateAssets().get(0).assetId());
        assertEquals("CLEAN", detail.fileSecurityStatus());
        verify(files, never()).createOrGet(any());
        verify(files, never()).sumStoredBytes(any());
        verify(storage, never()).put(anyString(), any(Path.class));
        verify(outbox).append(any(OutboxEvent.class));
    }

    @Test
    void uploadByRestrictedActorCannotAppendToOthersBatch() {
        when(access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, REQUEST))
                .thenReturn(producerContext);
        when(uploadJobs.findBatch(workspaceId, batchId))
                .thenReturn(Optional.of(new UploadBatch(batchId, workspaceId, UUID.randomUUID(), NOW)));

        assertThrows(
                ApplicationExceptions.NotFound.class,
                () -> service.upload(
                        workspaceId,
                        batchId,
                        command("note.txt", "text/plain", HELLO.length, HELLO),
                        actorId,
                        REQUEST));
    }

    @Test
    void confirmCreateAssetCreatesAssetAndAttachesFile() {
        UUID fileId = UUID.randomUUID();
        ContentFile file = storedFile(fileId, SecurityStatus.CLEAN);
        UploadJob job = readyJob(file);
        stubConfirm(job, file);
        UUID assetId = UUID.randomUUID();
        when(assetService.create(workspaceId, "复习指南", actorId, REQUEST))
                .thenReturn(Asset.reconstitute(assetId, workspaceId, "复习指南", AssetStatus.DRAFT, NOW, NOW, 0L));

        UploadJobDetail detail = service.confirm(
                workspaceId, job.id(), ConfirmAction.CREATE_ASSET, null, "复习指南", null, null, actorId, REQUEST);

        assertEquals(UploadJobStatus.IMPORTED, detail.job().status());
        assertEquals(ConfirmAction.CREATE_ASSET, detail.job().confirmAction());
        assertEquals(assetId, detail.job().resultAssetId());
        verify(fileService).attachExistingFile(workspaceId, assetId, fileId, actorId, REQUEST);
        verify(uploadJobs).update(job);
        verify(audit)
                .recordSuccess(
                        any(AuditContext.class), eq(AuditAction.UPLOAD_JOB_CONFIRM), eq("UploadJob"), eq(job.id()));
    }

    @Test
    void confirmRequiresTitleForCreateAsset() {
        UUID fileId = UUID.randomUUID();
        ContentFile file = storedFile(fileId, SecurityStatus.CLEAN);
        UploadJob job = readyJob(file);
        stubConfirm(job, file);

        assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> service.confirm(
                        workspaceId, job.id(), ConfirmAction.CREATE_ASSET, null, "  ", null, null, actorId, REQUEST));
        verifyNoInteractions(assetService, fileService);
        verify(uploadJobs, never()).update(any());
    }

    @Test
    void confirmSameActionIsIdempotentAndDifferentActionConflicts() {
        UUID fileId = UUID.randomUUID();
        ContentFile file = storedFile(fileId, SecurityStatus.CLEAN);
        UploadJob job = readyJob(file);
        UUID assetId = UUID.randomUUID();
        job.confirm(ConfirmAction.CREATE_ASSET, assetId, null, NOW);
        stubConfirm(job, file);

        UploadJobDetail repeated = service.confirm(
                workspaceId, job.id(), ConfirmAction.CREATE_ASSET, null, "复习指南", null, null, actorId, REQUEST);
        assertEquals(assetId, repeated.job().resultAssetId());
        verifyNoInteractions(assetService, fileService);
        verify(uploadJobs, never()).update(any());

        assertThrows(
                ApplicationExceptions.Conflict.class,
                () -> service.confirm(
                        workspaceId,
                        job.id(),
                        ConfirmAction.LINK_EXISTING,
                        assetId,
                        null,
                        null,
                        null,
                        actorId,
                        REQUEST));
    }

    @Test
    void confirmLinkExistingAndSkipMoveJobToExpectedState() {
        UUID fileId = UUID.randomUUID();
        ContentFile file = storedFile(fileId, SecurityStatus.CLEAN);
        UploadJob linkJob = readyJob(file);
        stubConfirm(linkJob, file);
        UUID assetId = UUID.randomUUID();

        UploadJobDetail linked = service.confirm(
                workspaceId, linkJob.id(), ConfirmAction.LINK_EXISTING, assetId, null, null, null, actorId, REQUEST);
        assertEquals(UploadJobStatus.IMPORTED, linked.job().status());
        assertEquals(assetId, linked.job().resultAssetId());
        verify(fileService).attachExistingFile(workspaceId, assetId, fileId, actorId, REQUEST);
        verifyNoInteractions(assetService, versionService);

        UploadJob skipJob = readyJob(file);
        when(uploadJobs.lockById(workspaceId, skipJob.id())).thenReturn(Optional.of(skipJob));
        org.mockito.Mockito.lenient()
                .when(uploadJobs.findById(workspaceId, skipJob.id()))
                .thenReturn(Optional.of(skipJob));
        UploadJobDetail skipped = service.confirm(
                workspaceId, skipJob.id(), ConfirmAction.SKIP, null, null, null, null, actorId, REQUEST);
        assertEquals(UploadJobStatus.CANCELLED, skipped.job().status());
        assertEquals(ConfirmAction.SKIP, skipped.job().confirmAction());
    }

    @Test
    void confirmAppendVersionUsesDeterministicKeyAndRejectsForeignFiles() {
        UUID fileId = UUID.randomUUID();
        ContentFile file = storedFile(fileId, SecurityStatus.CLEAN);
        UploadJob job = readyJob(file);
        stubConfirm(job, file);
        UUID assetId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        VersionContent content = versionContent(List.of(fileId));
        UUID requestKey = UUID.nameUUIDFromBytes(("upload-job:" + job.id()).getBytes(StandardCharsets.UTF_8));
        AssetVersion version = mock(AssetVersion.class);
        when(version.id()).thenReturn(versionId);
        when(versionService.create(workspaceId, assetId, requestKey, null, content, actorId, REQUEST))
                .thenReturn(version);

        UploadJobDetail detail = service.confirm(
                workspaceId, job.id(), ConfirmAction.APPEND_VERSION, assetId, null, null, content, actorId, REQUEST);
        assertEquals(versionId, detail.job().resultVersionId());
        verify(fileService).attachExistingFile(workspaceId, assetId, fileId, actorId, REQUEST);

        UploadJob otherJob = readyJob(file);
        when(uploadJobs.lockById(workspaceId, otherJob.id())).thenReturn(Optional.of(otherJob));
        org.mockito.Mockito.lenient()
                .when(uploadJobs.findById(workspaceId, otherJob.id()))
                .thenReturn(Optional.of(otherJob));
        VersionContent foreign = versionContent(List.of(UUID.randomUUID()));
        assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> service.confirm(
                        workspaceId,
                        otherJob.id(),
                        ConfirmAction.APPEND_VERSION,
                        assetId,
                        null,
                        null,
                        foreign,
                        actorId,
                        REQUEST));
    }

    @Test
    void confirmRejectsInfectedFileAndNotReadyJob() {
        UUID fileId = UUID.randomUUID();
        ContentFile infected = storedFile(fileId, SecurityStatus.INFECTED);
        UploadJob job = readyJob(infected);
        stubConfirm(job, infected);
        assertThrows(
                ApplicationExceptions.Conflict.class,
                () -> service.confirm(
                        workspaceId, job.id(), ConfirmAction.CREATE_ASSET, null, "标题", null, null, actorId, REQUEST));
        verify(uploadJobs, never()).update(any());
        verifyNoInteractions(assetService, fileService);

        UploadJob rejected = UploadJob.failed(
                workspaceId, batchId, "note.txt", "text/plain", actorId, NOW, "", "EMPTY_FILE", "文件内容不能为空");
        when(uploadJobs.lockById(workspaceId, rejected.id())).thenReturn(Optional.of(rejected));
        org.mockito.Mockito.lenient()
                .when(uploadJobs.findById(workspaceId, rejected.id()))
                .thenReturn(Optional.of(rejected));
        assertThrows(
                ApplicationExceptions.Conflict.class,
                () -> service.confirm(
                        workspaceId, rejected.id(), ConfirmAction.SKIP, null, null, null, null, actorId, REQUEST));
    }

    @Test
    void cancelReadyJobAndRejectImportedJob() {
        UUID fileId = UUID.randomUUID();
        ContentFile file = storedFile(fileId, SecurityStatus.CLEAN);
        UploadJob job = readyJob(file);
        stubConfirm(job, file);

        UploadJobDetail cancelled = service.cancel(workspaceId, job.id(), actorId, REQUEST);
        assertEquals(UploadJobStatus.CANCELLED, cancelled.job().status());
        verify(uploadJobs).update(job);

        UploadJob imported = readyJob(file);
        imported.confirm(ConfirmAction.CREATE_ASSET, UUID.randomUUID(), null, NOW);
        when(uploadJobs.lockById(workspaceId, imported.id())).thenReturn(Optional.of(imported));
        org.mockito.Mockito.lenient()
                .when(uploadJobs.findById(workspaceId, imported.id()))
                .thenReturn(Optional.of(imported));
        assertThrows(UploadJobStateException.class, () -> service.cancel(workspaceId, imported.id(), actorId, REQUEST));
    }

    @Test
    void listFiltersByRestrictedActorAndGetHidesOtherUploader() {
        when(access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, REQUEST))
                .thenReturn(producerContext);
        UploadJob own = UploadJob.failed(
                workspaceId, batchId, "own.txt", "text/plain", actorId, NOW, "", "EMPTY_FILE", "文件内容不能为空");
        UploadJobFilter expectedFilter = new UploadJobFilter(actorId, null, null, null, null, null, null);
        when(uploadJobs.list(workspaceId, expectedFilter, 0, 21)).thenReturn(List.of(own));

        PageResult<UploadJobDetail> page = service.list(
                workspaceId,
                new UploadJobFilter(null, null, null, null, null, null, null),
                new PageRequest(0, 20),
                actorId,
                REQUEST);
        assertEquals(1, page.items().size());
        assertEquals(own.id(), page.items().get(0).job().id());

        UploadJob foreign = UploadJob.failed(
                workspaceId, batchId, "other.txt", "text/plain", UUID.randomUUID(), NOW, "", "EMPTY_FILE", "文件内容不能为空");
        when(uploadJobs.findById(workspaceId, foreign.id())).thenReturn(Optional.of(foreign));
        assertThrows(
                ApplicationExceptions.NotFound.class, () -> service.get(workspaceId, foreign.id(), actorId, REQUEST));
    }

    @Test
    void listNormalizesOperatorFiltersAndValidatesInput() {
        when(access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, REQUEST))
                .thenReturn(operatorContext);
        UUID uploader = UUID.randomUUID();
        OffsetDateTime from = NOW.minusDays(1);
        OffsetDateTime to = NOW.plusDays(1);
        UploadJobFilter expected =
                new UploadJobFilter(uploader, UploadJobStatus.FAILED, batchId, "txt", "EMPTY_FILE", from, to);
        when(uploadJobs.list(workspaceId, expected, 0, 21)).thenReturn(List.of());

        PageResult<UploadJobDetail> page = service.list(
                workspaceId,
                new UploadJobFilter(uploader, UploadJobStatus.FAILED, batchId, ".TXT", " empty_file ", from, to),
                new PageRequest(0, 20),
                actorId,
                REQUEST);
        assertTrue(page.items().isEmpty());
        verify(uploadJobs).list(workspaceId, expected, 0, 21);

        assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> service.list(
                        workspaceId,
                        new UploadJobFilter(null, null, null, "bad*ext", null, null, null),
                        new PageRequest(0, 20),
                        actorId,
                        REQUEST));
        assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> service.list(
                        workspaceId,
                        new UploadJobFilter(null, null, null, null, "X".repeat(65), null, null),
                        new PageRequest(0, 20),
                        actorId,
                        REQUEST));
        assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> service.list(
                        workspaceId,
                        new UploadJobFilter(null, null, null, null, null, to, from),
                        new PageRequest(0, 20),
                        actorId,
                        REQUEST));
    }

    @Test
    void listReturnsEmptyWhenRestrictedActorRequestsOtherUploader() {
        when(access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, REQUEST))
                .thenReturn(producerContext);

        PageResult<UploadJobDetail> page = service.list(
                workspaceId,
                new UploadJobFilter(UUID.randomUUID(), null, null, null, null, null, null),
                new PageRequest(0, 20),
                actorId,
                REQUEST);
        assertTrue(page.items().isEmpty());
        verify(uploadJobs, never()).list(eq(workspaceId), any(UploadJobFilter.class), eq(0L), eq(21));
    }

    @Test
    void retryFailedJobCreatesNewReadyJobWithOriginalNameAndSourceLink() throws Exception {
        when(access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, REQUEST))
                .thenReturn(operatorContext);
        UploadBatch batch = UploadBatch.create(workspaceId, actorId, NOW);
        UploadJob original = UploadJob.failed(
                workspaceId, batch.id(), "note.txt", "text/plain", actorId, NOW, "", "EMPTY_FILE", "文件为空");
        when(uploadJobs.lockById(workspaceId, original.id())).thenReturn(Optional.of(original));
        org.mockito.Mockito.lenient()
                .when(uploadJobs.findById(workspaceId, original.id()))
                .thenReturn(Optional.of(original));
        when(uploadJobs.hasActiveRetry(workspaceId, original.id())).thenReturn(false);
        when(uploadJobs.findBatch(workspaceId, batch.id())).thenReturn(Optional.of(batch));
        when(files.findBySha256(eq(workspaceId), anyString())).thenReturn(Optional.empty());
        when(files.sumStoredBytes(workspaceId)).thenReturn(0L);
        when(storage.open(anyString())).thenAnswer(invocation -> new ByteArrayInputStream(HELLO));
        when(files.createOrGet(any(ContentFile.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(uploadJobs.create(any(UploadJob.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(files.findById(eq(workspaceId), any(UUID.class))).thenReturn(Optional.empty());

        UploadJobDetail detail = service.retry(
                workspaceId,
                original.id(),
                command("different-name.txt", "text/plain", HELLO.length, HELLO),
                actorId,
                REQUEST);

        UploadJob retried = detail.job();
        assertEquals(UploadJobStatus.READY_FOR_CONFIRM, retried.status());
        assertEquals("different-name.txt", retried.originalName());
        assertEquals(original.id(), retried.retryOfJobId());
        assertEquals(UploadJobStatus.FAILED, original.status());
        verify(uploadJobs).create(any(UploadJob.class));
        verify(audit)
                .recordSuccess(
                        any(AuditContext.class), eq(AuditAction.UPLOAD_JOB_RETRY), eq("UploadJob"), eq(retried.id()));
    }

    @Test
    void retryRejectsNonRetryableStatusAndActiveRetryAndMissingFile() {
        when(access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, REQUEST))
                .thenReturn(operatorContext);
        UploadJob ready = readyJob(storedFile(UUID.randomUUID(), SecurityStatus.CLEAN));
        when(uploadJobs.lockById(workspaceId, ready.id())).thenReturn(Optional.of(ready));
        org.mockito.Mockito.lenient()
                .when(uploadJobs.findById(workspaceId, ready.id()))
                .thenReturn(Optional.of(ready));
        assertThrows(
                ApplicationExceptions.Conflict.class,
                () -> service.retry(
                        workspaceId,
                        ready.id(),
                        command("note.txt", "text/plain", HELLO.length, HELLO),
                        actorId,
                        REQUEST));
        verifyNoInteractions(storage);

        UploadJob failed = UploadJob.failed(
                workspaceId, batchId, "note.txt", "text/plain", actorId, NOW, "", "EMPTY_FILE", "文件为空");
        when(uploadJobs.lockById(workspaceId, failed.id())).thenReturn(Optional.of(failed));
        org.mockito.Mockito.lenient()
                .when(uploadJobs.findById(workspaceId, failed.id()))
                .thenReturn(Optional.of(failed));
        when(uploadJobs.hasActiveRetry(workspaceId, failed.id())).thenReturn(true);
        assertThrows(
                ApplicationExceptions.Conflict.class,
                () -> service.retry(
                        workspaceId,
                        failed.id(),
                        command("note.txt", "text/plain", HELLO.length, HELLO),
                        actorId,
                        REQUEST));
        verifyNoInteractions(storage);

        assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> service.retry(workspaceId, failed.id(), null, actorId, REQUEST));
    }

    @Test
    void cancelBatchCancelsPendingAndFailedJobsButKeepsImported() {
        when(access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, REQUEST))
                .thenReturn(operatorContext);
        UploadBatch batch = UploadBatch.create(workspaceId, actorId, NOW);
        when(uploadJobs.findBatch(workspaceId, batch.id())).thenReturn(Optional.of(batch));
        UploadJob ready = UploadJob.ready(
                workspaceId,
                batch.id(),
                "ready.txt",
                "text/plain",
                actorId,
                NOW,
                UUID.randomUUID(),
                HELLO.length,
                "text/plain",
                "text/plain",
                "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
                null);
        UploadJob failed = UploadJob.failed(
                workspaceId, batch.id(), "failed.txt", "text/plain", actorId, NOW, "", "EMPTY_FILE", "文件为空");
        UploadJob imported = UploadJob.ready(
                workspaceId,
                batch.id(),
                "imported.txt",
                "text/plain",
                actorId,
                NOW,
                UUID.randomUUID(),
                HELLO.length,
                "text/plain",
                "text/plain",
                "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
                null);
        imported.confirm(ConfirmAction.CREATE_ASSET, UUID.randomUUID(), null, NOW);
        UploadJob cancelled = UploadJob.failed(
                workspaceId, batch.id(), "cancelled.txt", "text/plain", actorId, NOW, "", "EMPTY_FILE", "文件为空");
        cancelled.cancel(NOW);
        List<UploadJob> jobs = List.of(ready, failed, imported, cancelled);
        when(uploadJobs.listByBatch(workspaceId, batch.id(), null)).thenReturn(jobs);
        for (UploadJob job : jobs) {
            when(uploadJobs.lockById(workspaceId, job.id())).thenReturn(Optional.of(job));
            org.mockito.Mockito.lenient()
                    .when(uploadJobs.findById(workspaceId, job.id()))
                    .thenReturn(Optional.of(job));
        }

        UploadBatchCancelResult result = service.cancelBatch(workspaceId, batch.id(), actorId, REQUEST);

        assertEquals(4, result.totalJobs());
        assertEquals(2, result.cancelledCount());
        assertEquals(1, result.importedKeptCount());
        assertEquals(1, result.alreadyCancelledCount());
        assertEquals(UploadJobStatus.CANCELLED, ready.status());
        assertEquals(UploadJobStatus.CANCELLED, failed.status());
        assertEquals(UploadJobStatus.IMPORTED, imported.status());
        assertEquals(UploadJobStatus.CANCELLED, cancelled.status());
        verify(uploadJobs).update(ready);
        verify(uploadJobs).update(failed);
        verify(uploadJobs, never()).update(imported);
        verify(uploadJobs, never()).update(cancelled);
        verify(audit)
                .recordSuccess(
                        any(AuditContext.class),
                        eq(AuditAction.UPLOAD_BATCH_CANCEL),
                        eq("UploadBatch"),
                        eq(batch.id()));
    }

    @Test
    void batchDetailSummarizesVisibleJobsAndHidesForeignBatch() {
        when(access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, REQUEST))
                .thenReturn(producerContext);
        UploadBatch ownBatch = UploadBatch.create(workspaceId, actorId, NOW);
        when(uploadJobs.findBatch(workspaceId, ownBatch.id())).thenReturn(Optional.of(ownBatch));
        UploadJob ready = UploadJob.ready(
                workspaceId,
                ownBatch.id(),
                "ready.txt",
                "text/plain",
                actorId,
                NOW,
                UUID.randomUUID(),
                HELLO.length,
                "text/plain",
                "text/plain",
                "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
                null);
        UploadJob failed = UploadJob.failed(
                workspaceId, ownBatch.id(), "failed.txt", "text/plain", actorId, NOW, "", "EMPTY_FILE", "文件为空");
        when(uploadJobs.listByBatch(workspaceId, ownBatch.id(), actorId)).thenReturn(List.of(ready, failed));

        UploadBatchDetail detail = service.batchDetail(workspaceId, ownBatch.id(), actorId, REQUEST);

        assertEquals(2, detail.totalJobs());
        assertEquals(1, detail.readyCount());
        assertEquals(1, detail.failedCount());
        assertEquals(0, detail.importedCount());

        UploadBatch foreignBatch = UploadBatch.create(workspaceId, UUID.randomUUID(), NOW);
        when(uploadJobs.findBatch(workspaceId, foreignBatch.id())).thenReturn(Optional.of(foreignBatch));
        assertThrows(
                ApplicationExceptions.NotFound.class,
                () -> service.batchDetail(workspaceId, foreignBatch.id(), actorId, REQUEST));
    }

    @Test
    void createBatchRecordsCreatorAndWorkspace() {
        when(access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, REQUEST))
                .thenReturn(operatorContext);
        when(uploadJobs.createBatch(any(UploadBatch.class))).thenAnswer(invocation -> invocation.getArgument(0));

        UploadBatch batch = service.createBatch(workspaceId, actorId, REQUEST);
        assertEquals(workspaceId, batch.workspaceId());
        assertEquals(actorId, batch.createdBy());
        assertNotNull(batch.id());
    }

    private VersionContent versionContent(List<UUID> fileIds) {
        SourceLicense license = new SourceLicense(
                "SELF_AUTHORED",
                "Synthetic source",
                "Example team",
                "Created",
                NOW,
                "Internal source",
                "Synthetic evidence",
                Set.of("EXTERNAL"),
                Set.of("advisors"),
                Set.of("LOCAL"),
                Set.of("CN"),
                NOW.minusDays(1),
                NOW.plusDays(30));
        return new VersionContent("Guide v1", "guide", Set.of(), fileIds, license, null);
    }
}
