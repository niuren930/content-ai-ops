package com.contentaiops.platform.file;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.file.FileDownloadPolicy;
import com.contentaiops.platform.domain.DomainMessages;
import com.contentaiops.platform.domain.file.AssetFile;
import com.contentaiops.platform.domain.file.ContentFile;
import com.contentaiops.platform.domain.file.ContentProcessingStatus;
import com.contentaiops.platform.domain.file.InvalidFileException;
import com.contentaiops.platform.domain.file.SecurityStatus;
import com.contentaiops.platform.domain.file.UploadStatus;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class ContentFileTest {
    private static final OffsetDateTime CREATED_AT = OffsetDateTime.of(2026, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);
    private static final String SHA256 = "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824";

    /** 发布还需确认登记，单独下载安全校验仅要求扫描通过，并保留各入口原有提示。 */
    @ParameterizedTest
    @EnumSource(SecurityStatus.class)
    void distinguishesDownloadSafetyFromPublicationReadiness(SecurityStatus status) {
        for (UploadStatus upload : UploadStatus.values()) {
            ContentFile file = ContentFile.reconstitute(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    "lesson.txt",
                    5,
                    "text/plain",
                    SHA256,
                    "object-key",
                    upload,
                    status,
                    ContentProcessingStatus.NOT_STARTED,
                    1,
                    CREATED_AT);
            assertEquals(
                    upload == UploadStatus.IMPORTED && status == SecurityStatus.CLEAN, file.isReadyForPublication());
            if (status == SecurityStatus.CLEAN) {
                FileDownloadPolicy.ASSET.requireClean(file);
                FileDownloadPolicy.DELIVERY.requireClean(file);
                continue;
            }
            boolean pending = status == SecurityStatus.NOT_SCANNED || status == SecurityStatus.SCANNING;
            Class<? extends RuntimeException> failure =
                    pending ? ApplicationExceptions.Conflict.class : ApplicationExceptions.Forbidden.class;
            String assetMessage = pending
                    ? ErrorMessages.FILE_SECURITY_PENDING
                    : status == SecurityStatus.INFECTED
                            ? ErrorMessages.FILE_QUARANTINED
                            : ErrorMessages.FILE_SCAN_FAILED_BLOCKED;
            String deliveryMessage =
                    pending ? "文件仍在安全扫描中" : status == SecurityStatus.INFECTED ? "隔离文件不能下载" : "安全检查失败的文件不能下载";
            assertEquals(
                    assetMessage,
                    assertThrows(failure, () -> FileDownloadPolicy.ASSET.requireClean(file))
                            .getMessage());
            assertEquals(
                    deliveryMessage,
                    assertThrows(failure, () -> FileDownloadPolicy.DELIVERY.requireClean(file))
                            .getMessage());
        }
    }

    @Test
    void normalizesFileNameMimeTypeAndInitialStatuses() {
        UUID workspaceId = UUID.randomUUID();
        ContentFile file = ContentFile.create(
                UUID.randomUUID(),
                workspaceId,
                "C:\\fakepath\\课程资料.PDF",
                128,
                "Text/Plain; charset=UTF-8",
                SHA256.toUpperCase(),
                "workspaces/" + workspaceId + "/objects/file.bin",
                CREATED_AT);

        assertEquals("课程资料.PDF", file.originalName());
        assertEquals("text/plain", file.mimeType());
        assertEquals(SHA256, file.sha256());
        assertEquals("UPLOADED", file.uploadStatus().name());
        assertEquals("NOT_SCANNED", file.securityStatus().name());
        assertEquals("NOT_STARTED", file.contentProcessingStatus().name());
        assertEquals(1, file.storageRevision());
    }

    @Test
    void fallsBackToSafeDefaultsForBlankNameAndInvalidMimeType() {
        assertEquals("unnamed-file", ContentFile.normalizeOriginalName("  "));
        assertEquals("application/octet-stream", ContentFile.normalizeMimeType("not/a/valid/type"));
        assertEquals("application/octet-stream", ContentFile.normalizeMimeType("   "));
    }

    @Test
    void rejectsEmptyContentAndInvalidDigest() {
        InvalidFileException empty = assertThrows(
                InvalidFileException.class,
                () -> ContentFile.create(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "empty.txt",
                        0,
                        "text/plain",
                        SHA256,
                        "object-key",
                        CREATED_AT));
        assertEquals(DomainMessages.FILE_MUST_NOT_BE_EMPTY, empty.getMessage());

        InvalidFileException digest = assertThrows(InvalidFileException.class, () -> ContentFile.requireSha256("abc"));
        assertEquals(DomainMessages.FILE_SHA256_INVALID, digest.getMessage());
    }

    @Test
    void rejectsAttachmentAcrossWorkspaceBoundary() {
        UUID workspaceId = UUID.randomUUID();
        ContentFile file = ContentFile.create(
                UUID.randomUUID(), workspaceId, "lesson.txt", 3, "text/plain", SHA256, "object-key", CREATED_AT);

        assertThrows(
                IllegalArgumentException.class,
                () -> AssetFile.create(UUID.randomUUID(), UUID.randomUUID(), file, UUID.randomUUID(), CREATED_AT));
    }

    @Test
    void enforcesSecurityScanStateTransitions() {
        ContentFile file = ContentFile.create(
                UUID.randomUUID(), UUID.randomUUID(), "lesson.txt", 5, "text/plain", SHA256, "object-key", CREATED_AT);

        file.beginSecurityScan(CREATED_AT.plusSeconds(1));
        assertEquals(SecurityStatus.SCANNING, file.securityStatus());
        assertEquals(CREATED_AT.plusSeconds(1), file.updatedAt());

        file.completeSecurityScan(SecurityStatus.CLEAN, CREATED_AT.plusSeconds(2));
        assertEquals(SecurityStatus.CLEAN, file.securityStatus());
        assertThrows(
                IllegalStateException.class,
                () -> file.completeSecurityScan(SecurityStatus.INFECTED, CREATED_AT.plusSeconds(3)));

        ContentFile failed = ContentFile.create(
                UUID.randomUUID(), UUID.randomUUID(), "retry.txt", 5, "text/plain", SHA256, "object-key-2", CREATED_AT);
        failed.beginSecurityScan(CREATED_AT.plusSeconds(1));
        failed.failSecurityScan(CREATED_AT.plusSeconds(2));
        assertEquals(SecurityStatus.SCAN_FAILED, failed.securityStatus());
        failed.beginSecurityScan(CREATED_AT.plusSeconds(3));
        assertEquals(SecurityStatus.SCANNING, failed.securityStatus());
    }
}
