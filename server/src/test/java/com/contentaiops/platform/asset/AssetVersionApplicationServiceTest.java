package com.contentaiops.platform.asset;

import static com.contentaiops.platform.asset.AssetVersionTest.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.contentaiops.platform.application.asset.AssetVersionApplicationService;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.file.AssetFileApplicationService;
import com.contentaiops.platform.application.port.out.asset.*;
import com.contentaiops.platform.application.port.out.distribution.ContentInvalidationPort;
import com.contentaiops.platform.application.port.out.file.*;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workspace.*;
import com.contentaiops.platform.domain.asset.*;
import com.contentaiops.platform.domain.file.*;
import com.contentaiops.platform.domain.workspace.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AssetVersionApplicationServiceTest {
    @Mock
    AssetVersionRepository versions;

    @Mock
    AssetRepository assets;

    @Mock
    AssetFileRepository attachments;

    @Mock
    ContentFileRepository files;

    @Mock
    WorkspaceRepository workspaces;

    @Mock
    WorkspaceAccessService access;

    @Mock
    AuditService audit;

    @Mock
    AssetFileApplicationService fileAccess;

    @Mock
    ContentInvalidationPort distributionInvalidation;

    /** 既有人工路径无需调用整理服务。 */
    @Mock
    com.contentaiops.platform.application.asset.MetadataAdviceService metadataAdvice;

    AssetVersionApplicationService service;
    final RequestMetadata request = new RequestMetadata("request", "trace");

    @BeforeEach
    void setup() {
        service = new AssetVersionApplicationService(
                versions,
                assets,
                attachments,
                files,
                workspaces,
                access,
                audit,
                fileAccess,
                distributionInvalidation,
                Clock.fixed(NOW.toInstant(), ZoneOffset.UTC),
                metadataAdvice,
                org.mockito.Mockito.mock(com.contentaiops.platform.application.extension.IndustryQuality.class));
    }

    void writable(UUID actor, WorkspacePermission permission) {
        when(access.require(WORKSPACE, actor, permission, request))
                .thenReturn(new WorkspaceContext(
                        WORKSPACE,
                        actor,
                        new WorkspaceMembership(
                                WORKSPACE, actor, "user", "User", WorkspaceRole.OPERATOR, MembershipStatus.ACTIVE)));
        when(assets.findById(WORKSPACE, ASSET))
                .thenReturn(Optional.of(Asset.reconstitute(ASSET, WORKSPACE, "Asset", AssetStatus.DRAFT, NOW, NOW, 0)));
    }

    ContentFile file(SecurityStatus security) {
        return ContentFile.reconstitute(
                FILE,
                WORKSPACE,
                "guide.txt",
                5,
                "text/plain",
                "a".repeat(64),
                "private/key",
                UploadStatus.IMPORTED,
                security,
                ContentProcessingStatus.NOT_STARTED,
                1,
                NOW);
    }

    @Test
    void createFreezesFilesAndDoesNotChangeCurrentPublishedPointer() {
        writable(AUTHOR, WorkspacePermission.ASSET_WRITE);
        UUID key = UUID.randomUUID();
        when(versions.findRequest(WORKSPACE, ASSET, AUTHOR, key)).thenReturn(Optional.empty());
        when(versions.nextNumber(WORKSPACE, ASSET)).thenReturn(2);
        when(attachments.find(WORKSPACE, ASSET, FILE))
                .thenReturn(Optional.of(AssetFile.create(WORKSPACE, ASSET, file(SecurityStatus.CLEAN), AUTHOR, NOW)));
        var created = service.create(WORKSPACE, ASSET, key, null, content(), AUTHOR, request);
        assertEquals(2, created.number());
        assertEquals(VersionStatus.DRAFT, created.status());
        verify(files).markImported(WORKSPACE, FILE);
        verify(versions, never()).setCurrent(any(), any(), any());
    }

    @Test
    void repeatedConfirmationReturnsExistingVersionAndRejectsDifferentPayload() {
        writable(AUTHOR, WorkspacePermission.ASSET_WRITE);
        var existing = draft();
        when(versions.findRequest(WORKSPACE, ASSET, AUTHOR, existing.requestKey()))
                .thenReturn(Optional.of(existing));
        assertEquals(
                existing, service.create(WORKSPACE, ASSET, existing.requestKey(), null, content(), AUTHOR, request));
        var different = new VersionContent("Changed", "guide", Set.of(), List.of(FILE), license(), null);
        assertThrows(
                ApplicationExceptions.Conflict.class,
                () -> service.create(WORKSPACE, ASSET, existing.requestKey(), null, different, AUTHOR, request));
        verify(versions, never()).create(any());
    }

    /** 配置变更后重放使用原审核要求；同键缺失当时必填字段仍返回冲突。 */
    @Test
    void replayUsesFrozenDefinition() {
        writable(AUTHOR, WorkspacePermission.ASSET_WRITE);
        var rule = new ContentTypeRule(
                "guide",
                "指引",
                1,
                true,
                List.of(new ContentTypeRule.Field("型号", ContentTypeRule.Kind.TEXT, true, List.of())),
                List.of(new ContentTypeRule.Check("MODEL", "核对型号")));
        var input = new VersionContent("手册", "guide", Set.of(), List.of(FILE), license(), null, Map.of("型号", "001"));
        var key = UUID.randomUUID();
        var existing = AssetVersion.create(WORKSPACE, ASSET, 1, null, key, input.governedBy(rule), AUTHOR, NOW);
        when(versions.findRequest(WORKSPACE, ASSET, AUTHOR, key)).thenReturn(Optional.of(existing));
        assertSame(existing, service.create(WORKSPACE, ASSET, key, null, input, AUTHOR, request));
        assertThrows(
                ApplicationExceptions.Conflict.class,
                () -> service.create(WORKSPACE, ASSET, key, null, content(), AUTHOR, request));
        verify(workspaces, never()).contentType(any(), any());
        verify(versions, never()).create(any());
    }

    @Test
    void staleReviewCannotOverwriteTheFirstDecision() {
        writable(REVIEWER, WorkspacePermission.ASSET_REVIEW);
        var approved = approved();
        when(versions.find(WORKSPACE, ASSET, approved.id())).thenReturn(Optional.of(approved));
        assertThrows(
                ApplicationExceptions.Conflict.class,
                () -> service.review(
                        WORKSPACE,
                        ASSET,
                        approved.id(),
                        1L,
                        false,
                        "Late rejection",
                        checks(false),
                        REVIEWER,
                        request));
        verify(versions, never()).appendDecision(any());
        verify(versions, never()).update(any());
    }

    @Test
    void reviewKeepsAnAppendOnlyChecklistAndLeavesPublishedPointerAlone() {
        writable(REVIEWER, WorkspacePermission.ASSET_REVIEW);
        var submitted = draft().submit(REVIEWER);
        when(versions.find(WORKSPACE, ASSET, submitted.id())).thenReturn(Optional.of(submitted));
        var result = service.review(
                WORKSPACE,
                ASSET,
                submitted.id(),
                submitted.lockVersion(),
                false,
                "Wrong scope",
                checks(false),
                REVIEWER,
                request);
        assertEquals(VersionStatus.CHANGES_REQUESTED, result.status());
        ArgumentCaptor<VersionDecision> saved = ArgumentCaptor.forClass(VersionDecision.class);
        verify(versions).appendDecision(saved.capture());
        assertEquals("Wrong scope", saved.getValue().reason());
        assertEquals(checks(false), saved.getValue().checks());
        verify(versions, never()).setCurrent(any(), any(), any());
    }

    @Test
    void publishingRejectsPendingSecurityAndOnlyMovesPointerAfterSuccessfulValidation() {
        writable(AUTHOR, WorkspacePermission.ASSET_PUBLISH);
        var ready = approved().verifyLicense(LicenseStatus.VERIFIED);
        when(versions.find(WORKSPACE, ASSET, ready.id())).thenReturn(Optional.of(ready));
        when(files.findById(WORKSPACE, FILE)).thenReturn(Optional.of(file(SecurityStatus.NOT_SCANNED)));
        assertThrows(
                ApplicationExceptions.Conflict.class,
                () -> service.publish(WORKSPACE, ASSET, ready.id(), ready.lockVersion(), scope(), AUTHOR, request));
        verify(versions, never()).setCurrent(any(), any(), any());
        when(files.findById(WORKSPACE, FILE)).thenReturn(Optional.of(file(SecurityStatus.CLEAN)));
        assertEquals(
                VersionStatus.PUBLISHED,
                service.publish(WORKSPACE, ASSET, ready.id(), ready.lockVersion(), scope(), AUTHOR, request)
                        .status());
        verify(workspaces, times(2)).lockQualification(WORKSPACE);
        verify(versions).setCurrent(WORKSPACE, ASSET, ready.id());
    }

    @Test
    void withdrawalClearsOnlyMatchingPointerAndDoesNotFallBackToOldDraft() {
        writable(AUTHOR, WorkspacePermission.ASSET_WITHDRAW);
        var published = approved().verifyLicense(LicenseStatus.VERIFIED).publish(scope(), NOW);
        when(versions.find(WORKSPACE, ASSET, published.id())).thenReturn(Optional.of(published));
        assertEquals(
                VersionStatus.WITHDRAWN,
                service.withdraw(WORKSPACE, ASSET, published.id(), published.lockVersion(), "Outdated", AUTHOR, request)
                        .status());
        verify(workspaces).lockQualification(WORKSPACE);
        verify(versions).clearCurrent(WORKSPACE, ASSET, published.id());
        verify(versions, never()).setCurrent(any(), any(), any());
    }

    @Test
    void versionDownloadRejectsWithdrawalAndExpiredLicenseBeforeOpeningAnyFile() {
        UUID actor = AUTHOR;
        when(access.require(WORKSPACE, actor, WorkspacePermission.ASSET_READ, request))
                .thenReturn(new WorkspaceContext(
                        WORKSPACE,
                        actor,
                        new WorkspaceMembership(
                                WORKSPACE, actor, "user", "User", WorkspaceRole.VIEWER, MembershipStatus.ACTIVE)));
        when(assets.findById(WORKSPACE, ASSET))
                .thenReturn(Optional.of(Asset.reconstitute(ASSET, WORKSPACE, "Asset", AssetStatus.DRAFT, NOW, NOW, 0)));
        var published = approved().verifyLicense(LicenseStatus.VERIFIED).publish(scope(), NOW);
        when(versions.find(WORKSPACE, ASSET, published.id())).thenReturn(Optional.of(published.withdraw()));
        assertThrows(
                ApplicationExceptions.Forbidden.class,
                () -> service.download(WORKSPACE, ASSET, published.id(), FILE, actor, request));
        var later = new AssetVersionApplicationService(
                versions,
                assets,
                attachments,
                files,
                workspaces,
                access,
                audit,
                fileAccess,
                distributionInvalidation,
                Clock.fixed(NOW.plusDays(30).toInstant(), ZoneOffset.UTC),
                metadataAdvice,
                org.mockito.Mockito.mock(com.contentaiops.platform.application.extension.IndustryQuality.class));
        when(versions.find(WORKSPACE, ASSET, published.id())).thenReturn(Optional.of(published));
        assertThrows(
                ApplicationExceptions.Forbidden.class,
                () -> later.download(WORKSPACE, ASSET, published.id(), FILE, actor, request));
        verifyNoInteractions(fileAccess);
    }
}
