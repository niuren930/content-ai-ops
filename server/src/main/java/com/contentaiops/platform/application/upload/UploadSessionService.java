package com.contentaiops.platform.application.upload;

import com.contentaiops.platform.application.audit.*;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.*;
import com.contentaiops.platform.application.file.*;
import com.contentaiops.platform.application.port.out.upload.UploadJobRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workspace.*;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.file.ContentFile;
import com.contentaiops.platform.domain.upload.*;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

/** 上传阶段采用独立短事务持久化，网络接收和内容探测不持有任务行锁。 */
@Service
public class UploadSessionService {
    private final UploadJobRepository jobs;
    private final WorkspaceRepository workspaces;
    private final WorkspaceAccessService access;
    private final FileIntakeService intake;
    private final AuditService audit;
    private final Clock clock;
    private final WorkspaceUploadPolicyService policies;
    /** 注入任务仓储、空间与当前权限检查及共用文件入口。 */
    public UploadSessionService(
            UploadJobRepository jobs,
            WorkspaceRepository workspaces,
            WorkspaceAccessService access,
            FileIntakeService intake,
            AuditService audit,
            Clock clock,
            WorkspaceUploadPolicyService policies) {
        this.jobs = jobs;
        this.workspaces = workspaces;
        this.access = access;
        this.intake = intake;
        this.audit = audit;
        this.clock = clock;
        this.policies = policies;
    }

    /** 上传前登记稳定队列身份，重试新建关联原记录的任务；原记录不可改写。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public UploadJob prepare(
            UUID workspaceId,
            UUID batchId,
            String name,
            String mime,
            long declaredSize,
            UUID retryOf,
            UUID requestKey,
            UUID actorId,
            RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        // 相同幂等键可能指向不同批次，空间锁确保查重和创建不会跨批次竞争。
        workspaces.lockQualification(workspaceId);
        var context = access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        if (declaredSize < 0) throw new ApplicationExceptions.BadRequest("声明文件大小不能为负数");
        if (requestKey == null) throw new ApplicationExceptions.BadRequest("准备上传必须提供幂等键");
        jobs.lockBatch(workspaceId, batchId);
        var batch =
                jobs.findBatch(workspaceId, batchId).orElseThrow(() -> new ApplicationExceptions.NotFound("上传批次不存在"));
        if (ContentScope.restrictedFileWriter(context) != null
                && !batch.createdBy().equals(actorId)) throw new ApplicationExceptions.NotFound("上传批次不存在");
        if (jobs.batchClosed(workspaceId, batchId)) throw new ApplicationExceptions.Conflict("批次已经取消，不能继续上传");
        String normalized = ContentFile.normalizeOriginalName(name);
        String declared = mime == null || mime.isBlank() ? "" : ContentFile.normalizeMimeType(mime);
        UUID id = UUID.nameUUIDFromBytes(
                (workspaceId + ":" + actorId + ":" + requestKey).getBytes(StandardCharsets.UTF_8));
        var existing = jobs.findById(workspaceId, id).orElse(null);
        if (existing != null) {
            Long originalSize = jobs.declaredSize(workspaceId, existing.id());
            if (!existing.batchId().equals(batchId)
                    || !existing.originalName().equals(normalized)
                    || !existing.declaredMimeType().equals(declared)
                    || !Objects.equals(existing.retryOfJobId(), retryOf)
                    || (originalSize != null && originalSize.longValue() != declaredSize))
                throw new ApplicationExceptions.Conflict("同一幂等键不能改变上传文件或批次");
            return existing;
        }
        if (retryOf != null) {
            var original = own(workspaceId, retryOf, actorId, request, true);
            if (!original.batchId().equals(batchId)
                    || (original.status() != UploadJobStatus.FAILED
                            && original.status() != UploadJobStatus.QUARANTINED))
                throw new ApplicationExceptions.Conflict("仅失败或隔离任务允许重新选择文件重试");
            if (jobs.hasActiveRetry(workspaceId, retryOf)) throw new ApplicationExceptions.Conflict("原任务已有有效重试项");
        }
        var queued = UploadJob.queued(
                        workspaceId, batchId, normalized, declared, actorId, OffsetDateTime.now(clock), retryOf)
                .withIdentity(id);
        var limits = policies.effective(workspaceId);
        if (declaredSize > limits.maxFileSizeBytes())
            queued = UploadJob.failed(
                            workspaceId,
                            batchId,
                            normalized,
                            declared,
                            actorId,
                            OffsetDateTime.now(clock),
                            "",
                            "FILE_TOO_LARGE",
                            "文件超过空间单文件上限 " + limits.maxFileSizeBytes() + " 字节")
                    .withIdentity(id);
        if (retryOf != null && queued.retryOfJobId() == null) queued = queued.withRetryOf(retryOf);
        jobs.create(queued);
        jobs.recordDeclaredSize(workspaceId, id, declaredSize);
        audit.recordSuccess(
                AuditContext.actor(workspaceId, actorId, request),
                retryOf == null ? AuditAction.UPLOAD_JOB_CREATE : AuditAction.UPLOAD_JOB_RETRY,
                "UploadJob",
                id);
        return queued;
    }
    /** 浏览器发起文件请求前先持久化传输阶段；重复开始同一传输保持幂等。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public UploadJob start(UUID workspaceId, UUID jobId, UUID actorId, RequestMetadata request) {
        var job = own(workspaceId, jobId, actorId, request, true);
        if (jobs.batchClosed(workspaceId, job.batchId())) throw new ApplicationExceptions.Conflict("批次已经取消");
        if (job.status() == UploadJobStatus.UPLOADING) return job;
        job.advance(UploadJobStatus.UPLOADING, OffsetDateTime.now(clock));
        jobs.update(job);
        return job;
    }
    /** 内容请求独占接收者；竞争失败不改变原传输的状态。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public UploadJob claim(UUID workspaceId, UUID jobId, UUID actorId, RequestMetadata request) {
        var job = own(workspaceId, jobId, actorId, request, true);
        if (jobs.batchClosed(workspaceId, job.batchId())) throw new ApplicationExceptions.Conflict("批次已经取消");
        if (job.status() != UploadJobStatus.UPLOADING || !jobs.claimTransfer(workspaceId, jobId))
            throw new ApplicationExceptions.Conflict("文件已被接收或正在处理，请刷新任务");
        return job;
    }

    /** 后台超时恢复不依赖已停用用户的权限，锁内复核实际更新时间避免终止活跃任务。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void expire(UploadJob snapshot) {
        jobs.lockBatch(snapshot.workspaceId(), snapshot.batchId());
        var job = jobs.lockById(snapshot.workspaceId(), snapshot.id()).orElse(null);
        if (job == null
                || !inFlight(job.status())
                || !job.updatedAt().isBefore(OffsetDateTime.now(clock).minusMinutes(30))) return;
        var outcome = UploadJob.failed(
                job.workspaceId(),
                job.batchId(),
                job.originalName(),
                job.declaredMimeType(),
                job.createdBy(),
                OffsetDateTime.now(clock),
                "",
                "UPLOAD_TIMEOUT",
                "上传长时间未完成，请重新选择文件重试");
        jobs.update(job.completeWith(outcome, OffsetDateTime.now(clock)));
        audit.recordSuccess(
                AuditContext.subject(
                        job.workspaceId(),
                        null,
                        "system:upload-recovery",
                        new RequestMetadata("upload-recovery-" + job.id(), "upload-recovery-" + job.id())),
                AuditAction.UPLOAD_JOB_INTERRUPTED,
                "UploadJob",
                job.id());
    }

    /** 完整接收与预检阶段独立提交，取消发生后不推进。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void phase(UUID workspaceId, UUID jobId, String phase, UUID actorId, RequestMetadata request) {
        var job = own(workspaceId, jobId, actorId, request, true);
        if (jobs.batchClosed(workspaceId, job.batchId())) throw new ApplicationExceptions.Conflict("批次已经取消");
        if (job.status() == UploadJobStatus.CANCELLED) throw new ApplicationExceptions.Conflict("上传已取消");
        job.advance(UploadJobStatus.valueOf(phase), OffsetDateTime.now(clock));
        jobs.update(job);
    }
    /** 存储和任务最终结果同事务提交；先空间、批次、任务加锁，取消后不会产生可用文件或关联。 */
    @Transactional
    public UploadJob complete(
            UUID workspaceId, UUID jobId, FileIntakeService.Staged staged, UUID actorId, RequestMetadata request) {
        workspaces.lockQualification(workspaceId);
        var job = own(workspaceId, jobId, actorId, request, true);
        if (jobs.batchClosed(workspaceId, job.batchId()) && inFlight(job.status())) {
            job.cancel(OffsetDateTime.now(clock));
            jobs.update(job);
            return job;
        }
        if (job.status() == UploadJobStatus.CANCELLED) return job;
        if (job.status() != UploadJobStatus.UPLOADING
                && job.status() != UploadJobStatus.UPLOADED
                && job.status() != UploadJobStatus.CHECKING) throw new ApplicationExceptions.Conflict("上传任务已经完成，请刷新队列");
        UploadJob outcome;
        var now = OffsetDateTime.now(clock);
        if (!staged.passed()) {
            outcome = staged.quarantined()
                    ? UploadJob.quarantined(
                            workspaceId,
                            job.batchId(),
                            job.originalName(),
                            job.declaredMimeType(),
                            actorId,
                            now,
                            staged.detectedMimeType(),
                            staged.failureCode(),
                            staged.failureReason())
                    : UploadJob.failed(
                            workspaceId,
                            job.batchId(),
                            job.originalName(),
                            job.declaredMimeType(),
                            actorId,
                            now,
                            staged.detectedMimeType(),
                            staged.failureCode(),
                            staged.failureReason());
        } else {
            try {
                var stored = intake.store(workspaceId, staged, request);
                outcome = UploadJob.ready(
                        workspaceId,
                        job.batchId(),
                        job.originalName(),
                        job.declaredMimeType(),
                        actorId,
                        now,
                        stored.file().id(),
                        staged.sizeBytes(),
                        staged.detectedMimeType(),
                        staged.mimeType(),
                        staged.sha256(),
                        stored.duplicateFileId());
            } catch (ApplicationExceptions.BadRequest | ApplicationExceptions.Conflict failure) {
                outcome = UploadJob.failed(
                        workspaceId,
                        job.batchId(),
                        job.originalName(),
                        job.declaredMimeType(),
                        actorId,
                        now,
                        staged.detectedMimeType(),
                        failure instanceof ApplicationExceptions.Conflict
                                ? "UPLOAD_POLICY_CHANGED"
                                : failure.getMessage().contains("配额")
                                        ? "WORKSPACE_QUOTA_EXCEEDED"
                                        : "STORAGE_VERIFY_FAILED",
                        failure.getMessage());
            }
        }
        var completed = job.completeWith(outcome, now);
        jobs.update(completed);
        return completed;
    }
    /** 网络、存储异常及超时仅标记当前未完成尝试，取消和既有成功结果不复活。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void fail(UUID workspaceId, UUID jobId, UUID actorId, String code, String reason, RequestMetadata request) {
        var job = own(workspaceId, jobId, actorId, request, true);
        if (!inFlight(job.status())) return;
        if (jobs.batchClosed(workspaceId, job.batchId())) {
            job.cancel(OffsetDateTime.now(clock));
            jobs.update(job);
            return;
        }
        var outcome = UploadJob.failed(
                workspaceId,
                job.batchId(),
                job.originalName(),
                job.declaredMimeType(),
                actorId,
                OffsetDateTime.now(clock),
                "",
                code,
                reason);
        jobs.update(job.completeWith(outcome, OffsetDateTime.now(clock)));
        audit.recordSuccess(
                AuditContext.actor(workspaceId, actorId, request),
                AuditAction.UPLOAD_JOB_INTERRUPTED,
                "UploadJob",
                jobId);
    }
    /** 检查传输是否被取消或已由超时恢复终止。 */
    public boolean stopped(UUID workspaceId, UUID jobId) {
        return jobs.findById(workspaceId, jobId)
                .map(job -> !inFlight(job.status()))
                .orElse(true);
    }
    /** 查询本人任务，写入先锁批次，再锁任务；广泛读取不授予替他人传输权限。 */
    public UploadJob own(UUID workspaceId, UUID jobId, UUID actorId, RequestMetadata request, boolean lock) {
        access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        var found = jobs.findById(workspaceId, jobId).orElseThrow(() -> new ApplicationExceptions.NotFound("上传任务不存在"));
        if (!found.createdBy().equals(actorId)) throw new ApplicationExceptions.NotFound("上传任务不存在");
        if (!lock) return found;
        jobs.lockBatch(workspaceId, found.batchId());
        return jobs.lockById(workspaceId, jobId).orElseThrow(() -> new ApplicationExceptions.NotFound("上传任务不存在"));
    }
    /** 上传进行中的有限阶段，用于取消、恢复和结果写回。 */
    public static boolean inFlight(UploadJobStatus status) {
        return Set.of(
                        UploadJobStatus.QUEUED,
                        UploadJobStatus.RETRYING,
                        UploadJobStatus.UPLOADING,
                        UploadJobStatus.UPLOADED,
                        UploadJobStatus.CHECKING)
                .contains(status);
    }
}
