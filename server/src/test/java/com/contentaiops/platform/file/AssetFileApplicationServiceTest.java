package com.contentaiops.platform.file;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.file.AssetFileApplicationService;
import com.contentaiops.platform.application.file.FileUploadCommand;
import com.contentaiops.platform.application.file.FileUploadPolicy;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.application.port.out.file.AssetFileRepository;
import com.contentaiops.platform.application.port.out.file.ContentFileRepository;
import com.contentaiops.platform.application.port.out.file.FileStorage;
import com.contentaiops.platform.application.port.out.processing.OutboxEventRepository;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.application.workspace.WorkspaceContext;
import com.contentaiops.platform.domain.asset.Asset;
import com.contentaiops.platform.domain.asset.AssetStatus;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.file.AssetFile;
import com.contentaiops.platform.domain.file.ContentFile;
import com.contentaiops.platform.domain.file.ContentProcessingStatus;
import com.contentaiops.platform.domain.file.SecurityStatus;
import com.contentaiops.platform.domain.file.UploadStatus;
import com.contentaiops.platform.domain.processing.OutboxEvent;
import com.contentaiops.platform.domain.workspace.MembershipStatus;
import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AssetFileApplicationServiceTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private static final RequestMetadata REQUEST = new RequestMetadata("request-1", "trace-1");
    private static final String SHA256 = "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824";

    @Mock
    private ContentFileRepository files;

    @Mock
    private AssetFileRepository assetFiles;

    @Mock
    private OutboxEventRepository outbox;

    @Mock
    private AssetRepository assets;

    @Mock
    private FileStorage storage;

    @Mock
    private WorkspaceAccessService access;

    @Mock
    private AuditService audit;

    private AssetFileApplicationService service;
    private final UUID workspaceId = UUID.randomUUID();
    private final UUID assetId = UUID.randomUUID();
    private final UUID actorId = UUID.randomUUID();
    private final WorkspaceContext workspaceContext = new WorkspaceContext(
            workspaceId,
            actorId,
            new WorkspaceMembership(
                    workspaceId, actorId, "actor", "Actor", WorkspaceRole.OPERATOR, MembershipStatus.ACTIVE));
    private final Asset asset = Asset.reconstitute(
            assetId,
            workspaceId,
            "Lesson",
            AssetStatus.DRAFT,
            OffsetDateTime.now(CLOCK),
            OffsetDateTime.now(CLOCK),
            0L);

    @BeforeEach
    void createService() throws Exception {
        org.mockito.Mockito.lenient()
                .when(storage.open(anyString()))
                .thenAnswer(invocation -> new ByteArrayInputStream("hello".getBytes(StandardCharsets.UTF_8)));
        service = new AssetFileApplicationService(
                files,
                assetFiles,
                outbox,
                assets,
                storage,
                access,
                audit,
                CLOCK,
                new com.contentaiops.platform.application.file.FileIntakeService(
                        files,
                        storage,
                        org.mockito.Mockito.mock(
                                com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository.class),
                        new com.contentaiops.platform.application.file.WorkspaceUploadPolicyService(
                                org.mockito.Mockito.mock(
                                        com.contentaiops.platform.application.port.out.file
                                                .WorkspaceUploadPolicyRepository.class),
                                org.mockito.Mockito.mock(
                                        com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository
                                                .class),
                                access,
                                audit,
                                new FileUploadPolicy(1024),
                                new com.contentaiops.platform.application.file.UploadPolicy(
                                        java.util.Set.of("txt"), 4096),
                                new com.contentaiops.platform.application.file.UploadPrechecker()),
                        new com.contentaiops.platform.application.file.UploadPrechecker(),
                        outbox,
                        CLOCK));
    }

    @Test
    void uploadStoresContentOnceAndAuditsTheFile() throws Exception {
        stubWritableAsset();
        when(files.findBySha256(workspaceId, SHA256)).thenReturn(Optional.empty());
        when(files.createOrGet(any(ContentFile.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(assetFiles.createOrGet(any(AssetFile.class))).thenAnswer(invocation -> invocation.getArgument(0));

        AssetFile uploaded = service.upload(
                workspaceId,
                assetId,
                new FileUploadCommand(
                        "C:\\temp\\lesson.txt",
                        "text/plain; charset=UTF-8",
                        5,
                        new ByteArrayInputStream("hello".getBytes(StandardCharsets.UTF_8))),
                actorId,
                REQUEST);

        ArgumentCaptor<ContentFile> fileCaptor = ArgumentCaptor.forClass(ContentFile.class);
        verify(files).createOrGet(fileCaptor.capture());
        ContentFile stored = fileCaptor.getValue();
        assertEquals("lesson.txt", stored.originalName());
        assertEquals("text/plain", stored.mimeType());
        assertEquals(SHA256, stored.sha256());
        assertEquals(5, stored.sizeBytes());
        assertEquals(workspaceId, uploaded.workspaceId());
        assertEquals(assetId, uploaded.assetId());
        verify(storage).put(anyString(), any(Path.class));
        verify(outbox).append(any(OutboxEvent.class));
        verify(audit)
                .recordSuccess(
                        AuditContext.actor(workspaceId, actorId, REQUEST),
                        AuditAction.FILE_UPLOAD,
                        "FileObject",
                        stored.id());
    }

    @Test
    void uploadReusesExistingContentWithSameDigest() throws Exception {
        stubWritableAsset();
        ContentFile existing = seededFile();
        AssetFile attachment = AssetFile.create(workspaceId, assetId, existing, actorId, OffsetDateTime.now(CLOCK));
        when(files.findBySha256(workspaceId, SHA256)).thenReturn(Optional.of(existing));
        when(storage.exists(existing.objectKey())).thenReturn(true);
        when(assetFiles.createOrGet(any(AssetFile.class))).thenReturn(attachment);

        AssetFile result = service.upload(
                workspaceId,
                assetId,
                new FileUploadCommand(
                        "copy.txt",
                        "text/plain",
                        5,
                        new ByteArrayInputStream("hello".getBytes(StandardCharsets.UTF_8))),
                actorId,
                REQUEST);

        assertSame(attachment, result);
        verify(storage, never()).put(anyString(), any(Path.class));
        verify(files, never()).createOrGet(any(ContentFile.class));
    }

    @Test
    void uploadRejectsMissingAssetAndOversizedFileBeforeStorage() throws Exception {
        stubWritableAsset();
        UUID foreignAssetId = UUID.randomUUID();
        when(assets.findById(workspaceId, foreignAssetId)).thenReturn(Optional.empty());

        assertThrows(
                ApplicationExceptions.NotFound.class,
                () -> service.upload(
                        workspaceId,
                        foreignAssetId,
                        new FileUploadCommand("a.txt", "text/plain", 1, new ByteArrayInputStream(new byte[] {1})),
                        actorId,
                        REQUEST));

        assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> service.upload(
                        workspaceId,
                        assetId,
                        new FileUploadCommand("a.txt", "text/plain", 2048, new ByteArrayInputStream(new byte[] {1})),
                        actorId,
                        REQUEST));
        verify(storage, never()).put(anyString(), any(Path.class));
    }

    @Test
    void uploadRejectsEmptyContent() throws Exception {
        stubWritableAsset();
        assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> service.upload(
                        workspaceId,
                        assetId,
                        new FileUploadCommand("empty.txt", "text/plain", 0, new ByteArrayInputStream(new byte[0])),
                        actorId,
                        REQUEST));
        verify(storage, never()).put(anyString(), any(Path.class));
    }

    @Test
    void uploadClosesStreamWhenPermissionIsDenied() {
        when(access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, REQUEST))
                .thenThrow(new ApplicationExceptions.Forbidden("无权限"));
        CloseTrackingInputStream content = new CloseTrackingInputStream("hello".getBytes(StandardCharsets.UTF_8));

        assertThrows(
                ApplicationExceptions.Forbidden.class,
                () -> service.upload(
                        workspaceId,
                        assetId,
                        new FileUploadCommand("lesson.txt", "text/plain", 5, content),
                        actorId,
                        REQUEST));

        assertTrue(content.isClosed());
    }

    @Test
    void uploadClosesStreamWhenDeclaredSizeExceedsLimit() {
        stubWritableAsset();
        CloseTrackingInputStream content = new CloseTrackingInputStream(new byte[] {1});

        assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> service.upload(
                        workspaceId,
                        assetId,
                        new FileUploadCommand("large.bin", "application/octet-stream", 2048, content),
                        actorId,
                        REQUEST));

        assertTrue(content.isClosed());
    }

    @Test
    void listUsesWorkspaceScopedAssetAndRecordsReadAudit() {
        when(access.require(workspaceId, actorId, WorkspacePermission.FILE_READ, REQUEST))
                .thenReturn(workspaceContext);
        when(assets.findById(workspaceId, assetId)).thenReturn(Optional.of(asset));
        when(assetFiles.findByAsset(workspaceId, assetId, 0L, 21)).thenReturn(List.of());

        var result = service.list(workspaceId, assetId, new PageRequest(0, 20), actorId, REQUEST);

        assertEquals(0, result.items().size());
        verify(audit)
                .recordSuccess(
                        AuditContext.actor(workspaceId, actorId, REQUEST), AuditAction.FILE_LIST, "Asset", assetId);
    }

    /** 最后一个有效关联在打开文件期间被撤回，关闭流并仅记录拒绝。 */
    @Test
    void downloadClosesStreamIfLastAttachmentIsWithdrawn() throws IOException {
        when(access.require(workspaceId, actorId, WorkspacePermission.FILE_READ, REQUEST))
                .thenReturn(workspaceContext);
        var file = seededFile();
        var stream = new CloseTrackingInputStream("hello".getBytes(StandardCharsets.UTF_8));
        when(files.findById(workspaceId, file.id())).thenReturn(Optional.of(file));
        when(assetFiles.hasActiveAsset(workspaceId, file.id())).thenReturn(true, false);
        when(storage.open(file.objectKey())).thenReturn(stream);
        assertThrows(
                ApplicationExceptions.Forbidden.class,
                () -> service.download(workspaceId, file.id(), actorId, REQUEST));
        assertTrue(stream.isClosed());
        verify(audit)
                .recordDenied(
                        AuditContext.actor(workspaceId, actorId, REQUEST),
                        AuditAction.FILE_DOWNLOAD,
                        "FileObject",
                        file.id());
        verify(audit, never()).recordReadSuccess(any(), any(), any(), any());
    }

    /** 审计持久化出错不得继续传输，不能将打开的句柄遗留给调用者。 */
    @Test
    void downloadClosesStreamIfAuditFails() throws IOException {
        when(access.require(workspaceId, actorId, WorkspacePermission.FILE_READ, REQUEST))
                .thenReturn(workspaceContext);
        var file = seededFile();
        var stream = new CloseTrackingInputStream("hello".getBytes(StandardCharsets.UTF_8));
        when(files.findById(workspaceId, file.id())).thenReturn(Optional.of(file));
        when(assetFiles.hasActiveAsset(workspaceId, file.id())).thenReturn(true);
        when(storage.open(file.objectKey())).thenReturn(stream);
        org.mockito.Mockito.doThrow(new IllegalStateException("模拟审计写入失败"))
                .when(audit)
                .recordReadSuccess(any(), any(), any(), any());
        assertThrows(IllegalStateException.class, () -> service.download(workspaceId, file.id(), actorId, REQUEST));
        assertTrue(stream.isClosed());
    }

    @Test
    void downloadOpensStoredContentAndRecordsReadAudit() throws Exception {
        when(access.require(workspaceId, actorId, WorkspacePermission.FILE_READ, REQUEST))
                .thenReturn(workspaceContext);
        ContentFile existing = seededFile();
        InputStream content = new ByteArrayInputStream("hello".getBytes(StandardCharsets.UTF_8));
        when(files.findById(workspaceId, existing.id())).thenReturn(Optional.of(existing));
        when(assetFiles.hasActiveAsset(workspaceId, existing.id())).thenReturn(true);
        when(storage.open(existing.objectKey())).thenReturn(content);

        var downloaded = service.download(workspaceId, existing.id(), actorId, REQUEST);

        assertSame(existing, downloaded.file());
        assertSame(content, downloaded.content());
        verify(audit)
                .recordReadSuccess(
                        AuditContext.actor(workspaceId, actorId, REQUEST),
                        AuditAction.FILE_DOWNLOAD,
                        "FileObject",
                        existing.id());
    }

    @Test
    void downloadRejectsInfectedFile() throws Exception {
        when(access.require(workspaceId, actorId, WorkspacePermission.FILE_READ, REQUEST))
                .thenReturn(workspaceContext);
        ContentFile infected = ContentFile.reconstitute(
                UUID.randomUUID(),
                workspaceId,
                "infected.txt",
                5,
                "text/plain",
                SHA256,
                "workspaces/" + workspaceId + "/objects/infected.bin",
                UploadStatus.UPLOADED,
                SecurityStatus.INFECTED,
                ContentProcessingStatus.NOT_STARTED,
                1,
                OffsetDateTime.now(CLOCK));
        when(files.findById(workspaceId, infected.id())).thenReturn(Optional.of(infected));

        ApplicationExceptions.Forbidden exception = assertThrows(
                ApplicationExceptions.Forbidden.class,
                () -> service.download(workspaceId, infected.id(), actorId, REQUEST));

        assertEquals(ErrorMessages.FILE_QUARANTINED, exception.getMessage());
        verify(storage, never()).open(anyString());
    }

    @Test
    void downloadRejectsFileThatHasNotPassedSecurityScan() throws Exception {
        when(access.require(workspaceId, actorId, WorkspacePermission.FILE_READ, REQUEST))
                .thenReturn(workspaceContext);
        ContentFile pending = ContentFile.reconstitute(
                UUID.randomUUID(),
                workspaceId,
                "pending.txt",
                5,
                "text/plain",
                SHA256,
                "workspaces/" + workspaceId + "/objects/pending.bin",
                UploadStatus.UPLOADED,
                SecurityStatus.SCANNING,
                ContentProcessingStatus.NOT_STARTED,
                1,
                OffsetDateTime.now(CLOCK));
        when(files.findById(workspaceId, pending.id())).thenReturn(Optional.of(pending));

        ApplicationExceptions.Conflict exception = assertThrows(
                ApplicationExceptions.Conflict.class,
                () -> service.download(workspaceId, pending.id(), actorId, REQUEST));

        assertEquals(ErrorMessages.FILE_SECURITY_PENDING, exception.getMessage());
        verify(storage, never()).open(anyString());
    }

    @Test
    void downloadRejectsCleanFileWhenEveryAssociatedAssetIsWithdrawn() throws Exception {
        when(access.require(workspaceId, actorId, WorkspacePermission.FILE_READ, REQUEST))
                .thenReturn(workspaceContext);
        ContentFile file = seededFile();
        when(files.findById(workspaceId, file.id())).thenReturn(Optional.of(file));
        when(assetFiles.hasActiveAsset(workspaceId, file.id())).thenReturn(false);
        var failure = assertThrows(
                ApplicationExceptions.Forbidden.class,
                () -> service.download(workspaceId, file.id(), actorId, REQUEST));
        assertEquals(ErrorMessages.FILE_ACCESS_UNAVAILABLE, failure.getMessage());
        verify(storage, never()).open(anyString());
        verify(audit)
                .recordDenied(
                        AuditContext.actor(workspaceId, actorId, REQUEST),
                        AuditAction.FILE_DOWNLOAD,
                        "FileObject",
                        file.id());
    }

    @Test
    void uploadingNewFileCannotMutatePublishedAssets() throws Exception {
        stubWritableAsset();
        asset.publish(OffsetDateTime.now(CLOCK));
        assertThrows(
                ApplicationExceptions.Conflict.class,
                () -> service.upload(
                        workspaceId,
                        assetId,
                        new FileUploadCommand(
                                "new.txt",
                                "text/plain",
                                5,
                                new ByteArrayInputStream("hello".getBytes(StandardCharsets.UTF_8))),
                        actorId,
                        REQUEST));
        verify(storage, never()).put(anyString(), any(Path.class));
        verify(assetFiles, never()).createOrGet(any());
    }

    /** 关联已扫描原件只写审计，待扫描原件仍需发出扫描事件。 */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(
            value = SecurityStatus.class,
            names = {"CLEAN", "NOT_SCANNED", "SCANNING"})
    void attachingExistingFileKeepsScanAndAuditObligations(SecurityStatus status) {
        stubWritableAsset();
        var file = seededFile(status);
        when(files.findById(workspaceId, file.id())).thenReturn(Optional.of(file));
        when(assetFiles.createOrGet(any(AssetFile.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.attachExistingFile(workspaceId, assetId, file.id(), actorId, REQUEST);

        verify(files).lockForUse(workspaceId, file.id());
        verify(outbox, org.mockito.Mockito.times(status == SecurityStatus.CLEAN ? 0 : 1))
                .append(any(OutboxEvent.class));
        verify(audit)
                .recordSuccess(
                        AuditContext.actor(workspaceId, actorId, REQUEST),
                        AuditAction.FILE_UPLOAD,
                        "FileObject",
                        file.id());
    }

    /** 默认使用通过扫描的测试原件。 */
    private ContentFile seededFile() {
        return seededFile(SecurityStatus.CLEAN);
    }

    /** 构造指定扫描状态的原件，验证关联操作的事件边界。 */
    private ContentFile seededFile(SecurityStatus status) {
        return ContentFile.reconstitute(
                UUID.randomUUID(),
                workspaceId,
                "lesson.txt",
                5,
                "text/plain",
                SHA256,
                "workspaces/" + workspaceId + "/objects/lesson.bin",
                UploadStatus.UPLOADED,
                status,
                ContentProcessingStatus.NOT_STARTED,
                1,
                OffsetDateTime.now(CLOCK));
    }

    @Test
    void combiningGlobalReadWithProducerDoesNotPermitUploadingToAnotherAuthorsAsset() throws Exception {
        WorkspaceMembership membership = new WorkspaceMembership(
                workspaceId,
                actorId,
                "actor",
                "Actor",
                java.util.Set.of(WorkspaceRole.VIEWER, WorkspaceRole.PRODUCER),
                MembershipStatus.ACTIVE,
                0L);
        when(access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, REQUEST))
                .thenReturn(new WorkspaceContext(workspaceId, actorId, membership));
        when(assets.findById(workspaceId, assetId)).thenReturn(Optional.of(asset));
        when(assets.isOwnedBy(workspaceId, assetId, actorId)).thenReturn(false);
        assertThrows(
                ApplicationExceptions.NotFound.class,
                () -> service.upload(
                        workspaceId,
                        assetId,
                        new FileUploadCommand("file.txt", "text/plain", 1, new ByteArrayInputStream(new byte[] {1})),
                        actorId,
                        REQUEST));
        verify(storage, never()).put(anyString(), any(Path.class));
    }

    @Test
    void anotherActiveAssetDoesNotAuthorizeReadingAnUnassignedFile() throws Exception {
        when(access.require(workspaceId, actorId, WorkspacePermission.FILE_READ, REQUEST))
                .thenReturn(new WorkspaceContext(
                        workspaceId,
                        actorId,
                        new WorkspaceMembership(
                                workspaceId,
                                actorId,
                                "reviewer",
                                "Reviewer",
                                WorkspaceRole.REVIEWER,
                                MembershipStatus.ACTIVE)));
        var file = seededFile();
        when(files.findById(workspaceId, file.id())).thenReturn(Optional.of(file));
        when(assetFiles.hasActiveAsset(workspaceId, file.id())).thenReturn(true);
        when(assetFiles.hasAccessibleAsset(workspaceId, file.id(), actorId)).thenReturn(false);
        assertThrows(
                ApplicationExceptions.Forbidden.class,
                () -> service.download(workspaceId, file.id(), actorId, REQUEST));
        verify(storage, never()).open(anyString());
    }

    @Test
    void publisherCannotListFilesOfUnpublishedWorkOrderStagingAsset() {
        WorkspaceMembership publisher = new WorkspaceMembership(
                workspaceId, actorId, "publisher", "Publisher", WorkspaceRole.PUBLISHER, MembershipStatus.ACTIVE);
        when(access.require(workspaceId, actorId, WorkspacePermission.FILE_READ, REQUEST))
                .thenReturn(new WorkspaceContext(workspaceId, actorId, publisher));
        when(assets.findById(workspaceId, assetId)).thenReturn(Optional.of(asset));
        when(assetFiles.isWorkOrderStagingAsset(workspaceId, assetId)).thenReturn(true);
        when(assets.isOwnedBy(workspaceId, assetId, actorId)).thenReturn(false);

        assertThrows(
                ApplicationExceptions.NotFound.class,
                () -> service.list(workspaceId, assetId, new PageRequest(0, 20), actorId, REQUEST));
        verify(assetFiles, never()).findByAsset(any(), any(), anyLong(), anyInt());
    }

    private void stubWritableAsset() {
        when(access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, REQUEST))
                .thenReturn(workspaceContext);
        when(assets.findById(workspaceId, assetId)).thenReturn(Optional.of(asset));
    }

    private static final class CloseTrackingInputStream extends ByteArrayInputStream {
        private boolean closed;

        private CloseTrackingInputStream(byte[] content) {
            super(content);
        }

        /** 记录底层上传流是否已被应用服务关闭。 */
        @Override
        public void close() throws IOException {
            closed = true;
            super.close();
        }

        private boolean isClosed() {
            return closed;
        }
    }
}
