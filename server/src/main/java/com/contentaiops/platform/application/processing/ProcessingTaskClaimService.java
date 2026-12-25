package com.contentaiops.platform.application.processing;

import com.contentaiops.platform.application.port.out.file.ContentFileRepository;
import com.contentaiops.platform.application.port.out.processing.ProcessingTaskRepository;
import com.contentaiops.platform.domain.file.ContentFile;
import com.contentaiops.platform.domain.file.SecurityStatus;
import com.contentaiops.platform.domain.processing.ProcessingTask;
import com.contentaiops.platform.domain.processing.ProcessingTaskType;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 在短事务内领取扫描任务并将文件置为 SCANNING。 */
@Service
public class ProcessingTaskClaimService {
    private final ProcessingTaskRepository tasks;
    private final ContentFileRepository files;
    private final ProcessingPolicy policy;
    private final Clock clock;

    /** 创建任务领取服务并注入任务仓储、文件仓储、策略与时钟。 */
    public ProcessingTaskClaimService(
            ProcessingTaskRepository tasks, ContentFileRepository files, ProcessingPolicy policy, Clock clock) {
        this.tasks = tasks;
        this.files = files;
        this.policy = policy;
        this.clock = clock;
    }

    /** 领取下一条任务并启动文件扫描状态；无任务时返回空。 */
    @Transactional
    public Optional<ScanWork> claimAndStart() {
        OffsetDateTime now = OffsetDateTime.now(clock);
        OffsetDateTime leaseBefore = now.minus(policy.taskLease());
        for (ProcessingTask exhausted : tasks.failExpiredExhausted(now, leaseBefore)) {
            markFileScanFailed(exhausted, now);
        }
        ProcessingTask task = tasks.claimNext(now, leaseBefore).orElse(null);
        if (task == null) {
            return Optional.empty();
        }
        if (task.taskType() != ProcessingTaskType.SECURITY_SCAN) {
            tasks.markFailed(task.id(), now, "不支持的异步任务类型");
            return Optional.empty();
        }
        ContentFile file =
                files.findById(task.workspaceId(), task.fileObjectId()).orElse(null);
        if (file == null) {
            tasks.markFailed(task.id(), now, "待处理文件不存在");
            return Optional.empty();
        }
        if (file.securityStatus() == SecurityStatus.CLEAN || file.securityStatus() == SecurityStatus.INFECTED) {
            tasks.markCompleted(task.id(), now);
            return Optional.empty();
        }
        try {
            file.beginSecurityScan(now);
            ContentFile scanning = files.updateSecurityStatus(file);
            return Optional.of(new ScanWork(task, scanning));
        } catch (RuntimeException exception) {
            String error = safeError(exception);
            if (task.canRetry()) {
                tasks.markRetry(task.id(), now.plusSeconds(5L * task.attempts()), error);
            } else {
                tasks.markFailed(task.id(), now, error);
            }
            return Optional.empty();
        }
    }

    /** 将租约过期的终态任务同步到文件安全状态，便于用户看到 SCAN_FAILED。 */
    private void markFileScanFailed(ProcessingTask task, OffsetDateTime now) {
        ContentFile file =
                files.findById(task.workspaceId(), task.fileObjectId()).orElse(null);
        if (file == null || file.securityStatus() != SecurityStatus.SCANNING) {
            return;
        }
        try {
            file.failSecurityScan(now);
            files.updateSecurityStatus(file);
        } catch (RuntimeException ignored) {
            // 并发状态已由其他处理推进时，保持文件当前状态并完成任务失败记录。
        }
    }

    /** 提取可持久化的简短失败原因。 */
    private String safeError(RuntimeException exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? exception.getClass().getSimpleName() : message;
    }
}
