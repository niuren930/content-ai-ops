package com.contentaiops.platform.application.processing;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.port.out.file.ContentFileRepository;
import com.contentaiops.platform.application.port.out.processing.ProcessingTaskRepository;
import com.contentaiops.platform.application.port.out.security.MalwareScanResult;
import com.contentaiops.platform.application.port.out.security.MalwareVerdict;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.file.SecurityStatus;
import java.time.Clock;
import java.time.OffsetDateTime;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 在短事务内提交扫描结果、任务状态与系统审计。 */
@Service
public class ProcessingCompletionService {
    private final ProcessingTaskRepository tasks;
    private final ContentFileRepository files;
    private final AuditService audit;
    private final Clock clock;

    /** 创建扫描完成服务并注入任务仓储、文件仓储、审计与时钟。 */
    public ProcessingCompletionService(
            ProcessingTaskRepository tasks, ContentFileRepository files, AuditService audit, Clock clock) {
        this.tasks = tasks;
        this.files = files;
        this.audit = audit;
        this.clock = clock;
    }

    /** 提交 CLEAN/INFECTED 结果，完成任务并写入系统审计。 */
    @Transactional
    public void complete(ScanWork work, MalwareScanResult result) {
        OffsetDateTime now = OffsetDateTime.now(clock);
        SecurityStatus target =
                result.verdict() == MalwareVerdict.CLEAN ? SecurityStatus.CLEAN : SecurityStatus.INFECTED;
        work.file().completeSecurityScan(target, now);
        files.updateSecurityStatus(work.file(), result.engine());
        tasks.markCompleted(work.task().id(), now);
        RequestMetadata metadata =
                new RequestMetadata(work.task().requestId(), work.task().traceId());
        audit.recordSuccess(
                AuditContext.subject(work.task().workspaceId(), null, "system:" + result.engine(), metadata),
                AuditAction.FILE_SECURITY_SCAN,
                "FileObject",
                work.file().id());
    }

    /** 将扫描失败置为可重试或永久失败，并同步文件安全状态。 */
    @Transactional
    public void fail(ScanWork work, String error, String engine) {
        OffsetDateTime now = OffsetDateTime.now(clock);
        work.file().failSecurityScan(now);
        files.updateSecurityStatus(work.file(), engine);
        if (work.task().canRetry()) {
            tasks.markRetry(work.task().id(), now.plusSeconds(5L * work.task().attempts()), error);
        } else {
            tasks.markFailed(work.task().id(), now, error);
        }
        audit.recordSuccess(
                AuditContext.subject(
                        work.task().workspaceId(),
                        null,
                        "system:security-scan",
                        new RequestMetadata(work.task().requestId(), work.task().traceId())),
                AuditAction.FILE_SECURITY_SCAN_FAILED,
                "FileObject",
                work.file().id());
    }
}
