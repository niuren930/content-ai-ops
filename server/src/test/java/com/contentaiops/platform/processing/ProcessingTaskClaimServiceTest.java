package com.contentaiops.platform.processing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.port.out.file.ContentFileRepository;
import com.contentaiops.platform.application.port.out.processing.ProcessingTaskRepository;
import com.contentaiops.platform.application.processing.ProcessingPolicy;
import com.contentaiops.platform.application.processing.ProcessingTaskClaimService;
import com.contentaiops.platform.domain.file.ContentFile;
import com.contentaiops.platform.domain.file.ContentProcessingStatus;
import com.contentaiops.platform.domain.file.SecurityStatus;
import com.contentaiops.platform.domain.file.UploadStatus;
import com.contentaiops.platform.domain.processing.ProcessingTask;
import com.contentaiops.platform.domain.processing.ProcessingTaskStatus;
import com.contentaiops.platform.domain.processing.ProcessingTaskType;
import java.time.Clock;
import java.time.Duration;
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
class ProcessingTaskClaimServiceTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private static final String SHA256 = "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824";

    @Mock
    private ProcessingTaskRepository tasks;

    @Mock
    private ContentFileRepository files;

    private ProcessingTaskClaimService service;
    private final OffsetDateTime now = OffsetDateTime.now(CLOCK);
    private final UUID workspaceId = UUID.randomUUID();
    private final UUID fileId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new ProcessingTaskClaimService(
                tasks, files, new ProcessingPolicy(5, 3, Duration.ofSeconds(300)), CLOCK);
        when(tasks.failExpiredExhausted(now, now.minusSeconds(300))).thenReturn(List.of());
    }

    @Test
    void optimisticConflictReturnsTaskToRetryQueueInsteadOfFailing() {
        ProcessingTask task = claimedTask(1);
        ContentFile file = file(SecurityStatus.NOT_SCANNED);
        when(tasks.claimNext(now, now.minusSeconds(300))).thenReturn(Optional.of(task));
        when(files.findById(workspaceId, fileId)).thenReturn(Optional.of(file));
        when(files.updateSecurityStatus(file)).thenThrow(new ApplicationExceptions.Conflict("并发冲突"));

        var result = service.claimAndStart();

        assertEquals(Optional.empty(), result);
        verify(tasks).markRetry(task.id(), now.plusSeconds(5), "并发冲突");
        verify(tasks, never()).markFailed(any(), any(), any());
    }

    @Test
    void expiredExhaustedTaskMarksFileAsScanFailed() {
        ProcessingTask task = claimedTask(3);
        ContentFile file = file(SecurityStatus.SCANNING);
        when(tasks.failExpiredExhausted(now, now.minusSeconds(300))).thenReturn(List.of(task));
        when(tasks.claimNext(now, now.minusSeconds(300))).thenReturn(Optional.empty());
        when(files.findById(workspaceId, fileId)).thenReturn(Optional.of(file));

        var result = service.claimAndStart();

        assertEquals(Optional.empty(), result);
        ArgumentCaptor<ContentFile> captor = ArgumentCaptor.forClass(ContentFile.class);
        verify(files).updateSecurityStatus(captor.capture());
        assertEquals(SecurityStatus.SCAN_FAILED, captor.getValue().securityStatus());
    }

    private ProcessingTask claimedTask(int attempts) {
        return ProcessingTask.reconstitute(
                UUID.randomUUID(),
                workspaceId,
                fileId,
                ProcessingTaskType.SECURITY_SCAN,
                ProcessingTaskStatus.PROCESSING,
                attempts,
                3,
                now,
                now,
                null,
                null,
                now,
                now);
    }

    private ContentFile file(SecurityStatus status) {
        ContentFile file = ContentFile.create(
                fileId,
                workspaceId,
                "lesson.txt",
                5,
                "text/plain",
                SHA256,
                "workspaces/" + workspaceId + "/objects/lesson.bin",
                now.minusSeconds(10));
        if (status == SecurityStatus.SCANNING) {
            file.beginSecurityScan(now.minusSeconds(5));
        }
        return ContentFile.reconstitute(
                file.id(),
                file.workspaceId(),
                file.originalName(),
                file.sizeBytes(),
                file.mimeType(),
                file.sha256(),
                file.objectKey(),
                UploadStatus.UPLOADED,
                status,
                ContentProcessingStatus.NOT_STARTED,
                1,
                file.createdAt(),
                now.minusSeconds(5),
                0L);
    }
}
