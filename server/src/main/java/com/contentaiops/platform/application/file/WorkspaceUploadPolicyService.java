package com.contentaiops.platform.application.file;

import com.contentaiops.platform.application.audit.*;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.port.out.file.WorkspaceUploadPolicyRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.file.WorkspaceUploadPolicy;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 配置空间限制；管理员只能在部署上限和已支持格式范围内设置，不扩大内容权限。 */
@Service
public class WorkspaceUploadPolicyService {
    private final WorkspaceUploadPolicyRepository repository;
    private final WorkspaceRepository workspaces;
    private final WorkspaceAccessService access;
    private final AuditService audit;
    private final FileUploadPolicy files;
    private final UploadPolicy defaults;
    private final UploadPrechecker prechecker;
    /** 注入空间策略、部署上限、鉴权与审计。 */
    public WorkspaceUploadPolicyService(
            WorkspaceUploadPolicyRepository repository,
            WorkspaceRepository workspaces,
            WorkspaceAccessService access,
            AuditService audit,
            FileUploadPolicy files,
            UploadPolicy defaults,
            UploadPrechecker prechecker) {
        this.repository = repository;
        this.workspaces = workspaces;
        this.access = access;
        this.audit = audit;
        this.files = files;
        this.defaults = defaults;
        this.prechecker = prechecker;
    }
    /** 内部入口读取当前有效策略；部署限制收紧时同时收紧空间配置。 */
    public WorkspaceUploadPolicy effective(UUID workspaceId) {
        var saved = repository
                .find(workspaceId)
                .orElse(new WorkspaceUploadPolicy(
                        defaults.allowedExtensions(), files.maxFileSizeBytes(), defaults.workspaceQuotaBytes(), 0));
        Set<String> allowed = saved.allowedExtensions().stream()
                .filter(defaults::allowsExtension)
                .filter(prechecker::supports)
                .collect(java.util.stream.Collectors.toSet());
        return new WorkspaceUploadPolicy(
                allowed,
                Math.min(saved.maxFileSizeBytes(), files.maxFileSizeBytes()),
                Math.min(saved.workspaceQuotaBytes(), defaults.workspaceQuotaBytes()),
                saved.lockVersion());
    }
    /** 上传人或空间管理员可以查看开始上传前必须展示的限制。 */
    @Transactional(readOnly = true)
    public WorkspaceUploadPolicy get(UUID workspaceId, UUID actorId, RequestMetadata request) {
        var member = access.requireMembership(workspaceId, actorId, request).membership();
        if (!member.allows(WorkspacePermission.WORKSPACE_MANAGE_MEMBERS))
            access.require(workspaceId, actorId, WorkspacePermission.FILE_WRITE, request);
        return effective(workspaceId);
    }
    /** 管理员并发安全地修改限制，不能配置超过部署能力的类型或容量。 */
    @Transactional
    public WorkspaceUploadPolicy update(
            UUID workspaceId, UUID actorId, WorkspaceUploadPolicy proposed, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, request);
        workspaces.lockQualification(workspaceId);
        access.require(workspaceId, actorId, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, request);
        long current = repository
                .find(workspaceId)
                .map(WorkspaceUploadPolicy::lockVersion)
                .orElse(0L);
        if (current != proposed.lockVersion()) throw new ApplicationExceptions.Conflict("上传策略已经变化，请刷新后重试");
        if (proposed.allowedExtensions().isEmpty()
                || proposed.maxFileSizeBytes() > files.maxFileSizeBytes()
                || proposed.workspaceQuotaBytes() > defaults.workspaceQuotaBytes()
                || proposed.allowedExtensions().stream()
                        .anyMatch(ext -> !defaults.allowsExtension(ext) || !prechecker.supports(ext)))
            throw new ApplicationExceptions.BadRequest("空间限制不能超过部署的文件类型、单文件上限和空间配额");
        var saved = new WorkspaceUploadPolicy(
                proposed.allowedExtensions(), proposed.maxFileSizeBytes(), proposed.workspaceQuotaBytes(), current + 1);
        repository.save(workspaceId, actorId, saved);
        audit.recordSuccess(
                AuditContext.actor(workspaceId, actorId, request),
                AuditAction.UPLOAD_POLICY_UPDATE,
                "Workspace",
                workspaceId);
        return saved;
    }
}
