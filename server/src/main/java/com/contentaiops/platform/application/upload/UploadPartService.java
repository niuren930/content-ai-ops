package com.contentaiops.platform.application.upload;

import com.contentaiops.platform.application.audit.*;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.file.FileIntakeService;
import com.contentaiops.platform.application.file.WorkspaceUploadPolicyService;
import com.contentaiops.platform.application.port.out.upload.*;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.upload.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 分片暂存与合并抢占使用短事务，网络请求和完整预检不得占用事务。 */
@Service
public class UploadPartService {
    /** 使用原任务的本人鉴权和批次锁。 */
    private final UploadSessionService sessions;
    /** 任务状态和准备时冻结的声明大小。 */
    private final UploadJobRepository jobs;
    /** 分片清单与字节存储端口。 */
    private final UploadParts parts;
    /** 与成员、空间策略变更串行化。 */
    private final WorkspaceRepository spaces;
    /** 分片接收时再次核对有效限制。 */
    private final WorkspaceUploadPolicyService policies;
    /** 登记和合并的审计，不记录文件摘要与内容。 */
    private final AuditService audit;
    /** 复用现有上传用例依赖。 */
    public UploadPartService(
            UploadSessionService sessions,
            UploadJobRepository jobs,
            UploadParts parts,
            WorkspaceRepository spaces,
            WorkspaceUploadPolicyService policies,
            AuditService audit) {
        this.sessions = sessions;
        this.jobs = jobs;
        this.parts = parts;
        this.spaces = spaces;
        this.policies = policies;
        this.audit = audit;
    }
    /** 进度只返回已接收的编号，不向调用者暴露服务器上冻结的摘要清单。
     * @param jobId 所属任务
     * @param partBytes 标准分片字节数
     * @param totalBytes 本次文件总字节数
     * @param received 已核对的分片编号，从零开始
     * @param receivedBytes 已接收字节数
     */
    public record Progress(UUID jobId, int partBytes, long totalBytes, List<Integer> received, long receivedBytes) {}
    /** 合并前冻结当前任务与摘要，供事务外顺序读取。
     * @param job 已验证的本人任务
     * @param manifest 不可变清单
     */
    public record Assembly(UploadJob job, UploadManifest manifest) {}
    /** 遵循空间、批次、任务顺序锁定，锁内复核本人权限。 */
    private UploadJob lock(UUID ws, UUID id, UUID actor, RequestMetadata request) {
        sessions.own(ws, id, actor, request, false);
        spaces.lockQualification(ws);
        var job = sessions.own(ws, id, actor, request, true);
        if (jobs.batchClosed(ws, job.batchId()) || job.status() != UploadJobStatus.UPLOADING || parts.claimed(ws, id))
            throw new ApplicationExceptions.Conflict("上传已取消、结束或正在合并，请刷新任务");
        return job;
    }
    /** 上传期间管理员收紧限制时，不允许继续接收不符合要求的字节。 */
    private long size(UploadJob job) {
        Long bytes = jobs.declaredSize(job.workspaceId(), job.id());
        var policy = policies.effective(job.workspaceId());
        if (bytes == null
                || bytes <= 0
                || bytes > policy.maxFileSizeBytes()
                || !policy.allowedExtensions().contains(FileIntakeService.extension(job.originalName())))
            throw new ApplicationExceptions.Conflict("当前文件不符合空间上传限制，请核对文件类型和大小");
        return bytes;
    }
    /** 登记或恢复原始清单，按空间总配额单独限制未扫描分片的暂存总量。 */
    @Transactional
    public Progress begin(UUID ws, UUID id, List<String> hashes, UUID actor, RequestMetadata request) {
        var job = lock(ws, id, actor, request);
        var manifest = new UploadManifest(size(job), hashes);
        var rows = parts.list(ws, id);
        if (rows.isEmpty()) {
            if (manifest.sizeBytes() > policies.effective(ws).workspaceQuotaBytes() - parts.reserved(ws))
                throw new ApplicationExceptions.Conflict("分片暂存空间不足，请取消不再需要的上传任务");
            parts.create(ws, id, manifest);
            parts.touch(ws, id);
            audit.recordSuccess(
                    AuditContext.actor(ws, actor, request), AuditAction.UPLOAD_PARTS_BEGIN, "UploadJob", id);
        } else manifest.requireSame(rows.stream().map(UploadParts.Part::sha256).toList());
        return progress(id, manifest, rows);
    }
    /** 读取当前进度不延期，也不允许其他上传人代查。 */
    @Transactional(readOnly = true)
    public Progress progress(UUID ws, UUID id, UUID actor, RequestMetadata request) {
        var job = sessions.own(ws, id, actor, request, false);
        var rows = parts.list(ws, id);
        if (job.status() != UploadJobStatus.UPLOADING
                || rows.isEmpty()
                || parts.claimed(ws, id)
                || jobs.batchClosed(ws, job.batchId())) throw new ApplicationExceptions.NotFound("没有可续传的分片任务");
        return progress(id, manifest(job, rows), rows);
    }
    /** 分片存量按真实收到的完整片计量，重复请求不重复累计。 */
    private Progress progress(UUID id, UploadManifest manifest, List<UploadParts.Part> rows) {
        var numbers = rows.stream()
                .filter(UploadParts.Part::received)
                .map(UploadParts.Part::number)
                .toList();
        return new Progress(
                id,
                UploadManifest.PART_BYTES,
                manifest.sizeBytes(),
                numbers,
                numbers.stream().mapToLong(manifest::length).sum());
    }
    /** 重建清单只依赖首次登记的摘要，不能以客户端新值代替。 */
    private UploadManifest manifest(UploadJob job, List<UploadParts.Part> rows) {
        if (rows.isEmpty()) throw new ApplicationExceptions.Conflict("请先登记分片清单");
        return new UploadManifest(
                size(job), rows.stream().map(UploadParts.Part::sha256).toList());
    }
    /** 请求到达后先校验长度和摘要，重复提交即使已收到也须逐字节身份一致。 */
    @Transactional
    public void put(UUID ws, UUID id, int number, byte[] bytes, UUID actor, RequestMetadata request) {
        var job = lock(ws, id, actor, request);
        var part = parts.find(ws, id, number);
        if (part == null) throw new ApplicationExceptions.BadRequest("请先登记清单并核对分片编号");
        UploadManifest.verifyPart(size(job), number, part.sha256(), bytes);
        if (part.received()) return;
        if (parts.put(ws, id, number, bytes) != 1) throw new ApplicationExceptions.Conflict("分片状态已改变，请重新核对进度");
        parts.touch(ws, id);
    }
    /** 不完整清单不消耗合并权，恢复时仍可补齐缺片。 */
    @Transactional
    public Assembly claim(UUID ws, UUID id, UUID actor, RequestMetadata request) {
        var job = lock(ws, id, actor, request);
        var rows = parts.list(ws, id);
        var manifest = manifest(job, rows);
        if (rows.stream().anyMatch(part -> !part.received()))
            throw new ApplicationExceptions.Conflict("尚有未上传的分片，请续传后再合并");
        if (!parts.claim(ws, id)) throw new ApplicationExceptions.Conflict("已有合并任务，请刷新进度");
        audit.recordSuccess(AuditContext.actor(ws, actor, request), AuditAction.UPLOAD_PARTS_ASSEMBLE, "UploadJob", id);
        return new Assembly(job, manifest);
    }
}
