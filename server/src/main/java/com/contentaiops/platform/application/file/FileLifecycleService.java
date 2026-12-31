package com.contentaiops.platform.application.file;

import com.contentaiops.platform.application.audit.*;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.pagination.*;
import com.contentaiops.platform.application.port.out.file.*;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workspace.*;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.file.*;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import java.io.IOException;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 重新授权后归档、恢复或清理文件，空间锁串行化引用创建、策略变更与生命周期变更。 */
@Service
public class FileLifecycleService {
    private final ContentFileRepository files;
    private final FileLifecycleRepository lifecycle;
    private final WorkspaceRepository workspaces;
    private final WorkspaceAccessService access;
    private final AuditService audit;
    private final FileRetentionService retention;
    private final FileIntakeService intake;
    private final TransactionalFileRemoval removal;
    private final Clock clock;
    /** 注入文件与引用仓储、当前授权、空间策略、完整性校验和可回滚存储删除。 */
    public FileLifecycleService(
            ContentFileRepository files,
            FileLifecycleRepository lifecycle,
            WorkspaceRepository workspaces,
            WorkspaceAccessService access,
            AuditService audit,
            FileRetentionService retention,
            FileIntakeService intake,
            TransactionalFileRemoval removal,
            Clock clock) {
        this.files = files;
        this.lifecycle = lifecycle;
        this.workspaces = workspaces;
        this.access = access;
        this.audit = audit;
        this.retention = retention;
        this.intake = intake;
        this.removal = removal;
        this.clock = clock;
    }
    /** 文件列表只返回当前读取范围内的元数据，支持查看归档与删除墓碑。 */
    @Transactional(readOnly = true)
    public PageResult<FileLifecycleView> list(
            UUID ws, FileLifecycleStatus status, PageRequest page, UUID actor, RequestMetadata request) {
        var context = access.require(ws, actor, WorkspacePermission.FILE_READ, request);
        var result = lifecycle
                .list(ws, readScope(context), status == null ? null : status.name(), page.offset(), page.fetchSize())
                .stream()
                .map(id -> view(context, find(ws, id)))
                .toList();
        audit.recordReadSuccess(
                AuditContext.actor(ws, actor, request), AuditAction.FILE_LIFECYCLE_READ, "Workspace", ws);
        return PageResult.fromFetched(result, page);
    }
    /** 首次检查只读取元数据和阻断原因，不产生指向文件的新审计引用。 */
    @Transactional(readOnly = true)
    public FileLifecycleView get(UUID ws, UUID fileId, UUID actor, RequestMetadata request) {
        var context = access.require(ws, actor, WorkspacePermission.FILE_READ, request);
        var file = find(ws, fileId);
        if (!lifecycle.visibleTo(ws, fileId, readScope(context))) throw new ApplicationExceptions.NotFound("文件不存在");
        return view(context, file);
    }
    /** 默认删除等价于业务归档；冻结版本、稿件、清单或反馈的文件拒绝归档。 */
    @Transactional
    public FileLifecycleView archive(
            UUID ws, UUID fileId, long version, String reason, UUID actor, RequestMetadata request) {
        var context = writeContext(ws, actor, request);
        var file = managed(context, fileId, request, AuditAction.FILE_ARCHIVE);
        if (file.lifecycleStatus() == FileLifecycleStatus.ARCHIVED) return view(context, file);
        requireVersion(file, version);
        if (file.lifecycleStatus() == FileLifecycleStatus.DELETED)
            throw new ApplicationExceptions.Conflict("文件已物理清理，不能归档");
        if (!lifecycle.references(ws, fileId, false).isEmpty())
            throw new ApplicationExceptions.Conflict("文件被冻结版本、稿件、清单或反馈引用，不能归档；请通过对应业务撤回流程处理");
        file.archive(OffsetDateTime.now(clock));
        lifecycle.update(file, requireReason(reason));
        audit.recordSuccess(AuditContext.actor(ws, actor, request), AuditAction.FILE_ARCHIVE, "FileObject", fileId);
        return view(context, find(ws, fileId));
    }
    /** 恢复前验证现存字节及摘要，不改变扫描、许可、上传任务或版本状态。 */
    @Transactional
    public FileLifecycleView restore(
            UUID ws, UUID fileId, long version, String reason, UUID actor, RequestMetadata request) {
        var context = writeContext(ws, actor, request);
        var file = managed(context, fileId, request, AuditAction.FILE_RESTORE);
        if (file.lifecycleStatus() == FileLifecycleStatus.ACTIVE) return view(context, file);
        requireVersion(file, version);
        if (file.lifecycleStatus() == FileLifecycleStatus.DELETED)
            throw new ApplicationExceptions.Conflict("物理清理的文件不可恢复，请重新上传创建新存储修订");
        try {
            intake.verifyStored(file);
        } catch (IOException error) {
            throw new ApplicationExceptions.StorageFailure("归档文件内容不可用，原状态保留", error);
        }
        file.restore(OffsetDateTime.now(clock));
        lifecycle.update(file, requireReason(reason));
        audit.recordSuccess(AuditContext.actor(ws, actor, request), AuditAction.FILE_RESTORE, "FileObject", fileId);
        return view(context, find(ws, fileId));
    }
    /** 仅管理员兼具文件写入范围可清理无任何历史引用的遗留文件，显式确认绑定文件摘要和并发版本。 */
    @Transactional
    public FileLifecycleView purge(
            UUID ws,
            UUID fileId,
            long version,
            String confirmation,
            String sha256,
            String reason,
            UUID actor,
            RequestMetadata request) {
        access.require(ws, actor, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, request);
        var context = writeContext(ws, actor, request);
        access.require(ws, actor, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, request);
        var file = managed(context, fileId, request, AuditAction.FILE_PURGE);
        if (!("DELETE " + fileId).equals(confirmation) || !file.sha256().equals(sha256))
            throw new ApplicationExceptions.BadRequest("必须二次输入 DELETE 加空格和完整文件标识，并提交核对过的摘要");
        if (file.lifecycleStatus() == FileLifecycleStatus.DELETED) return view(context, file);
        requireVersion(file, version);
        String checkedReason = requireReason(reason);
        var current = view(context, file);
        if (!current.deletionBlockers().isEmpty()) {
            // 拒绝审计同样成为引用，后续不能通过清理审计记录绕过本次保护。
            audit.recordDenied(AuditContext.actor(ws, actor, request), AuditAction.FILE_PURGE, "FileObject", fileId);
            throw new ApplicationExceptions.Conflict("文件物理清理被保护：" + String.join("、", current.deletionBlockers()));
        }
        removal.remove(file);
        file.purge(OffsetDateTime.now(clock));
        lifecycle.update(file, checkedReason);
        audit.recordSuccess(AuditContext.actor(ws, actor, request), AuditAction.FILE_PURGE, "FileObject", fileId);
        return view(context, find(ws, fileId));
    }
    /** 空间锁内重新检查当前权限，避免复用旧页面的角色和限制。 */
    private WorkspaceContext writeContext(UUID ws, UUID actor, RequestMetadata request) {
        access.require(ws, actor, WorkspacePermission.FILE_WRITE, request);
        workspaces.lockQualification(ws);
        return access.require(ws, actor, WorkspacePermission.FILE_WRITE, request);
    }
    /** 写入归属独立于读取范围；共享文件不能由受限制作人全局改动。 */
    private ContentFile managed(WorkspaceContext context, UUID fileId, RequestMetadata request, AuditAction action) {
        var file = find(context.workspaceId(), fileId);
        if (ContentScope.restrictedFileWriter(context) != null
                && !lifecycle.exclusivelyOwnedBy(context.workspaceId(), fileId, context.actorId())) {
            audit.recordDenied(
                    AuditContext.actor(context.workspaceId(), context.actorId(), request),
                    action,
                    "FileObject",
                    fileId);
            throw new ApplicationExceptions.NotFound("文件不存在或不在可修改范围");
        }
        lifecycle.lock(context.workspaceId(), fileId);
        return find(context.workspaceId(), fileId);
    }
    /** 每次以当前策略和引用重新计算删除阻断，不保存可能过时的允许结果。 */
    private FileLifecycleView view(WorkspaceContext context, ContentFile file) {
        UUID ws = context.workspaceId();
        var policy = retention.effective(ws);
        var archived = lifecycle.archivedAt(ws, file.id());
        var since = archived != null && archived.isAfter(file.createdAt()) ? archived : file.createdAt();
        var until = since.plusDays(policy.minimumRetentionDays());
        boolean manage = context.membership().allows(WorkspacePermission.FILE_WRITE)
                && (ContentScope.restrictedFileWriter(context) == null
                        || lifecycle.exclusivelyOwnedBy(ws, file.id(), context.actorId()));
        var blockers = new ArrayList<>(lifecycle.references(ws, file.id(), true));
        if (!policy.physicalDeletionEnabled()) blockers.add("PHYSICAL_DELETION_DISABLED");
        if (OffsetDateTime.now(clock).isBefore(until)) blockers.add("RETENTION_PERIOD");
        boolean purge = manage
                && context.membership().allows(WorkspacePermission.WORKSPACE_MANAGE_MEMBERS)
                && blockers.isEmpty()
                && file.lifecycleStatus() != FileLifecycleStatus.DELETED;
        return new FileLifecycleView(
                file.id(),
                file.originalName(),
                file.sizeBytes(),
                file.sha256(),
                file.mimeType(),
                file.lifecycleStatus(),
                file.securityStatus().name(),
                file.lockVersion(),
                file.createdAt(),
                file.updatedAt(),
                archived,
                until,
                lifecycle.references(ws, file.id(), false),
                List.copyOf(blockers),
                manage,
                purge);
    }
    /** 广泛读取只扩大普通资料范围，运营身份另行用于暂存管理。 */
    private FileReadScope readScope(WorkspaceContext context) {
        return new FileReadScope(
                context.actorId(),
                ContentScope.restrictedReader(context, WorkspacePermission.FILE_READ) == null,
                context.membership().roles().contains(WorkspaceRole.OPERATOR));
    }
    /** 按空间读取对象，跨空间与不存在均不泄露对象身份。 */
    private ContentFile find(UUID ws, UUID fileId) {
        return files.findById(ws, fileId).orElseThrow(() -> new ApplicationExceptions.NotFound("文件不存在"));
    }
    /** 生命周期与安全扫描共用版本，迟到请求必须刷新。 */
    private void requireVersion(ContentFile file, long expected) {
        if (file.lockVersion() != expected) throw new ApplicationExceptions.Conflict("文件状态已变化，请刷新后重试");
    }
    /** 所有业务变更都要求可审查的原因，禁止存储路径进入说明。 */
    private String requireReason(String reason) {
        if (reason == null || reason.isBlank() || reason.length() > 1000)
            throw new ApplicationExceptions.BadRequest("请填写不超过一千字的操作原因");
        return reason.trim();
    }
}
