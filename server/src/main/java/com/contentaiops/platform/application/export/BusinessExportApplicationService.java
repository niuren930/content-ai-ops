package com.contentaiops.platform.application.export;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.port.out.export.BusinessExportRepository;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.application.workspace.WorkspaceContext;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.export.FileManifestEntry;
import com.contentaiops.platform.domain.export.WorkspaceDataCounts;
import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 生成按当前权限裁剪的业务数量摘要和文件 SHA-256 清单，不导出内部存储键。 */
@Service
public class BusinessExportApplicationService {
    private static final int MANIFEST_LIMIT = 1000;
    private final BusinessExportRepository exports;
    private final WorkspaceAccessService access;
    private final AuditService audit;
    private final Clock clock;

    public BusinessExportApplicationService(
            BusinessExportRepository exports, WorkspaceAccessService access, AuditService audit, Clock clock) {
        this.exports = exports;
        this.access = access;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public BusinessExport preview(UUID workspaceId, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.EXPORT_DATA, request);
        WorkspaceMembership membership = context.membership();
        WorkspaceDataCounts counts = exports.counts(workspaceId);
        Map<String, Long> visible = new LinkedHashMap<>();
        if (membership.allows(WorkspacePermission.WORKSPACE_VIEW_AUDIT)) visible.put("members", counts.members());
        if (membership.allows(WorkspacePermission.ASSET_READ)) {
            visible.put("assets", counts.assets());
            visible.put("assetVersions", counts.assetVersions());
        }
        if (membership.allows(WorkspacePermission.FILE_READ)) visible.put("contentFiles", counts.contentFiles());
        if (membership.allows(WorkspacePermission.PLAN_READ)) visible.put("plans", counts.plans());
        if (membership.allows(WorkspacePermission.RELEASE_READ)) visible.put("releases", counts.releases());
        if (membership.allows(WorkspacePermission.CLAIM_READ)
                && membership.roles().stream()
                        .anyMatch(Set.of(
                                com.contentaiops.platform.domain.workspace.WorkspaceRole.OPERATOR,
                                com.contentaiops.platform.domain.workspace.WorkspaceRole.PUBLISHER,
                                com.contentaiops.platform.domain.workspace.WorkspaceRole.VIEWER)::contains)) {
            visible.put("claims", counts.claims());
        }
        if (membership.allows(WorkspacePermission.FEEDBACK_READ)) visible.put("feedbacks", counts.feedbacks());
        if (membership.allows(WorkspacePermission.WORKSPACE_VIEW_AUDIT)) {
            visible.put("auditEvents", counts.auditEvents());
        }
        boolean fileReadable = membership.allows(WorkspacePermission.FILE_READ);
        List<FileManifestEntry> manifest =
                fileReadable ? exports.fileManifest(workspaceId, 0, MANIFEST_LIMIT) : List.of();
        boolean complete = fileReadable && manifest.size() == counts.contentFiles();
        BusinessExport result =
                new BusinessExport(workspaceId, OffsetDateTime.now(clock), Map.copyOf(visible), manifest, complete);
        audit.recordReadSuccess(
                AuditContext.actor(workspaceId, actorId, request), AuditAction.EXPORT_CREATE, "Workspace", workspaceId);
        return result;
    }
}
