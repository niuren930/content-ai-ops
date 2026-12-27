package com.contentaiops.platform.application.file;

import com.contentaiops.platform.application.audit.*;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.port.out.file.FileLifecycleRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.file.FileRetentionPolicy;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 管理员配置保留策略，配置不触发自动删除也不解除引用保护。 */
@Service
public class FileRetentionService {
    private final FileLifecycleRepository repository;
    private final WorkspaceRepository workspaces;
    private final WorkspaceAccessService access;
    private final AuditService audit;
    /** 注入策略仓储、空间串行锁与权限和审计。 */
    public FileRetentionService(
            FileLifecycleRepository repository,
            WorkspaceRepository workspaces,
            WorkspaceAccessService access,
            AuditService audit) {
        this.repository = repository;
        this.workspaces = workspaces;
        this.access = access;
        this.audit = audit;
    }
    /** 内部读取当前策略，未配置返回关闭物理清理的默认值。 */
    public FileRetentionPolicy effective(UUID workspaceId) {
        return repository.policy(workspaceId).orElseGet(FileRetentionPolicy::defaults);
    }
    /** 管理员和文件读取人可查看策略，不扩大管理员正文权限。 */
    @Transactional(readOnly = true)
    public FileRetentionPolicy get(UUID ws, UUID actor, RequestMetadata request) {
        var context = access.requireMembership(ws, actor, request);
        if (!context.membership().allows(WorkspacePermission.WORKSPACE_MANAGE_MEMBERS))
            access.require(ws, actor, WorkspacePermission.FILE_READ, request);
        return effective(ws);
    }
    /** 空间锁内复核管理员和配置版本，首次与后续修改统一审计。 */
    @Transactional
    public FileRetentionPolicy update(UUID ws, UUID actor, FileRetentionPolicy proposed, RequestMetadata request) {
        access.require(ws, actor, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, request);
        workspaces.lockQualification(ws);
        access.require(ws, actor, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, request);
        var current = effective(ws);
        if (current.lockVersion() != proposed.lockVersion()) throw new ApplicationExceptions.Conflict("保留策略已变化，请刷新后重试");
        var saved = new FileRetentionPolicy(
                proposed.minimumRetentionDays(), proposed.physicalDeletionEnabled(), current.lockVersion() + 1);
        repository.savePolicy(ws, actor, saved);
        audit.recordSuccess(AuditContext.actor(ws, actor, request), AuditAction.FILE_RETENTION_UPDATE, "Workspace", ws);
        return saved;
    }
}
