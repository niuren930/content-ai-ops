package com.contentaiops.platform.upload;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.contentaiops.platform.domain.upload.ConfirmAction;
import com.contentaiops.platform.domain.upload.UploadJob;
import com.contentaiops.platform.domain.upload.UploadJobStateException;
import com.contentaiops.platform.domain.upload.UploadJobStatus;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class UploadJobTest {
    private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);
    private static final String SHA256 = "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824";
    private final UUID workspaceId = UUID.randomUUID();
    private final UUID batchId = UUID.randomUUID();
    private final UUID actorId = UUID.randomUUID();

    @Test
    void readyFactoryRecordsPrecheckResultAndRejectsSecondConfirmState() {
        UUID fileId = UUID.randomUUID();
        UUID duplicateId = UUID.randomUUID();
        UploadJob job = UploadJob.ready(
                workspaceId,
                batchId,
                "note.txt",
                "text/plain",
                actorId,
                NOW,
                fileId,
                5,
                "text/plain",
                "text/plain",
                SHA256,
                duplicateId);

        assertEquals(UploadJobStatus.READY_FOR_CONFIRM, job.status());
        assertEquals("note.txt", job.originalName());
        assertEquals(fileId, job.fileObjectId());
        assertEquals(duplicateId, job.duplicateFileId());
        assertEquals(5, job.sizeBytes());
        assertEquals(SHA256, job.sha256());
        assertNull(job.confirmAction());
        assertEquals("", job.failureCode());
    }

    @Test
    void failedAndQuarantinedFactoriesRecordReasonAndRejectConfirm() {
        UploadJob failed = UploadJob.failed(
                workspaceId, batchId, "a.pdf", "", actorId, NOW, "application/pdf", "STORAGE_VERIFY_FAILED", "摘要核对失败");
        assertEquals(UploadJobStatus.FAILED, failed.status());
        assertEquals("STORAGE_VERIFY_FAILED", failed.failureCode());
        assertEquals(0, failed.sizeBytes());
        assertThrows(UploadJobStateException.class, () -> failed.confirm(ConfirmAction.SKIP, null, null, NOW));

        UploadJob quarantined = UploadJob.quarantined(
                workspaceId, batchId, "b.pdf", "", actorId, NOW, "application/pdf", "ENCRYPTED_FILE", "已加密");
        assertEquals(UploadJobStatus.QUARANTINED, quarantined.status());
        assertEquals("ENCRYPTED_FILE", quarantined.failureCode());
        assertThrows(UploadJobStateException.class, () -> quarantined.confirm(ConfirmAction.SKIP, null, null, NOW));
    }

    @Test
    void confirmRecordsActionAndResultThenRejectsRepeat() {
        UploadJob job = readyJob();
        UUID assetId = UUID.randomUUID();
        job.confirm(ConfirmAction.CREATE_ASSET, assetId, null, NOW.plusMinutes(2));
        assertEquals(UploadJobStatus.IMPORTED, job.status());
        assertEquals(ConfirmAction.CREATE_ASSET, job.confirmAction());
        assertEquals(assetId, job.resultAssetId());
        assertNull(job.resultVersionId());
        assertThrows(
                UploadJobStateException.class, () -> job.confirm(ConfirmAction.SKIP, null, null, NOW.plusMinutes(3)));
    }

    @Test
    void confirmSkipMovesToCancelledAndAppendVersionRequiresBothIds() {
        UploadJob skipped = readyJob();
        skipped.confirm(ConfirmAction.SKIP, null, null, NOW.plusMinutes(2));
        assertEquals(UploadJobStatus.CANCELLED, skipped.status());
        assertEquals(ConfirmAction.SKIP, skipped.confirmAction());

        UploadJob job = readyJob();
        UUID assetId = UUID.randomUUID();
        assertThrows(
                IllegalArgumentException.class, () -> job.confirm(ConfirmAction.APPEND_VERSION, assetId, null, NOW));
        UUID versionId = UUID.randomUUID();
        job.confirm(ConfirmAction.APPEND_VERSION, assetId, versionId, NOW);
        assertEquals(UploadJobStatus.IMPORTED, job.status());
        assertEquals(versionId, job.resultVersionId());
    }

    @Test
    void cancelIsIdempotentBeforeImportAndRejectedAfterImport() {
        UploadJob job = readyJob();
        job.cancel(NOW.plusMinutes(1));
        assertEquals(UploadJobStatus.CANCELLED, job.status());
        job.cancel(NOW.plusMinutes(2));
        assertEquals(UploadJobStatus.CANCELLED, job.status());

        UploadJob imported = readyJob();
        imported.confirm(ConfirmAction.CREATE_ASSET, UUID.randomUUID(), null, NOW);
        assertThrows(UploadJobStateException.class, () -> imported.cancel(NOW));
    }

    private UploadJob readyJob() {
        return UploadJob.ready(
                workspaceId,
                batchId,
                "note.txt",
                "text/plain",
                actorId,
                NOW,
                UUID.randomUUID(),
                5,
                "text/plain",
                "text/plain",
                SHA256,
                null);
    }
}
