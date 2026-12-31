package com.contentaiops.platform.application.export;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.port.out.export.BusinessExportRepository;
import com.contentaiops.platform.application.workspace.ContentScope;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.application.workspace.WorkspaceContext;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.export.BusinessSection;
import com.contentaiops.platform.domain.export.FileManifestEntry;
import com.contentaiops.platform.domain.export.WorkspaceDataCounts;
import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonGenerator;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 生成按当前权限裁剪的业务摘要、明细和文件 SHA-256 清单，不导出内部存储键。 */
@Service
public class BusinessExportApplicationService {
    // 文件清单单次最多返回的条目数，超出后 complete 标记为 false
    private static final int MANIFEST_LIMIT = 1000;
    private final BusinessExportRepository exports;
    private final WorkspaceAccessService access;
    private final AuditService audit;
    private final Clock clock;

    /** 创建导出应用服务并注入导出仓储、权限服务、审计服务与时钟依赖。 */
    public BusinessExportApplicationService(
            BusinessExportRepository exports, WorkspaceAccessService access, AuditService audit, Clock clock) {
        this.exports = exports;
        this.access = access;
        this.audit = audit;
        this.clock = clock;
    }

    /** 仅在鉴权通过后打开输出，拒绝时保留标准错误响应。 */
    @FunctionalInterface
    public interface Destination {
        /** 获取当前下载的输出流，生命周期由调用方管理。 */
        OutputStream open() throws IOException;
    }

    /** 各栏目共用一次可重复读快照；流中断时不补齐残缺文档或记录成功。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void details(UUID workspaceId, UUID actorId, RequestMetadata request, Destination destination)
            throws IOException {
        var context = access.require(workspaceId, actorId, WorkspacePermission.EXPORT_DATA, request);
        var member = context.membership();
        try (var json = new JsonFactory()
                .createGenerator(destination.open())
                .disable(JsonGenerator.Feature.AUTO_CLOSE_TARGET)
                .disable(JsonGenerator.Feature.AUTO_CLOSE_JSON_CONTENT)) {
            json.writeStartObject();
            json.writeStringField("workspaceId", context.workspaceId().toString());
            json.writeStringField("generatedAt", OffsetDateTime.now(clock).toString());
            for (var section : BusinessSection.values()) {
                if (!member.allows(section.permission())) continue;
                json.writeArrayFieldStart(section.key());
                exports.details(
                        context.workspaceId(),
                        ContentScope.restrictedReader(context, section.permission()),
                        context.actorId(),
                        ContentScope.workOrderScope(member),
                        section,
                        row -> {
                            try {
                                json.writeRawValue(row);
                            } catch (IOException e) {
                                throw new UncheckedIOException(e);
                            }
                        });
                json.writeEndArray();
            }
            json.writeEndObject();
        }
        audit.recordReadSuccess(
                AuditContext.actor(workspaceId, actorId, request),
                AuditAction.EXPORT_DETAILS,
                "Workspace",
                workspaceId);
    }

    /** 生成按当前成员权限裁剪的业务数量摘要与文件 SHA-256 清单预览。 */
    @Transactional(readOnly = true)
    public BusinessExport preview(UUID workspaceId, UUID actorId, RequestMetadata request) {
        // 校验导出权限，后续各业务数量按成员拥有的读权限逐项裁剪
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.EXPORT_DATA, request);
        WorkspaceMembership membership = context.membership();
        // 摘要的文件、反馈和资产范围可能不同，同一范围只查一次。
        var assetActor = ContentScope.restrictedActor(context);
        var fileActor = ContentScope.restrictedReader(context, WorkspacePermission.FILE_READ);
        var feedbackActor = ContentScope.restrictedReader(context, WorkspacePermission.FEEDBACK_READ);
        WorkspaceDataCounts counts = exports.counts(workspaceId, assetActor);
        WorkspaceDataCounts alternate =
                java.util.Objects.equals(assetActor, fileActor) && java.util.Objects.equals(assetActor, feedbackActor)
                        ? counts
                        : exports.counts(workspaceId, assetActor == null ? actorId : null);
        var fileCounts = java.util.Objects.equals(assetActor, fileActor) ? counts : alternate;
        var feedbackCounts = java.util.Objects.equals(assetActor, feedbackActor) ? counts : alternate;
        Map<String, Long> visible = new LinkedHashMap<>();
        if (membership.allows(WorkspacePermission.WORKSPACE_VIEW_AUDIT)) visible.put("members", counts.members());
        if (membership.allows(WorkspacePermission.ASSET_READ)) {
            visible.put("assets", counts.assets());
            visible.put("assetVersions", counts.assetVersions());
        }
        if (membership.allows(WorkspacePermission.FILE_READ)) visible.put("contentFiles", fileCounts.contentFiles());
        if (membership.allows(WorkspacePermission.PLAN_READ)) visible.put("plans", counts.plans());
        if (membership.allows(WorkspacePermission.RELEASE_READ)) visible.put("releases", counts.releases());
        // 领取数量仅对具备领取读权限且属于运营/发布/查看角色的成员可见
        if (membership.allows(WorkspacePermission.CLAIM_READ) && membership.broadRead(WorkspacePermission.CLAIM_READ)) {
            visible.put("claims", counts.claims());
        }
        if (membership.allows(WorkspacePermission.FEEDBACK_READ)) visible.put("feedbacks", feedbackCounts.feedbacks());
        if (membership.allows(WorkspacePermission.WORKSPACE_VIEW_AUDIT)) {
            visible.put("auditEvents", counts.auditEvents());
        }
        // 无文件读权限时不返回文件清单；受清单上限截断或数量不一致时标记不完整
        boolean fileReadable = membership.allows(WorkspacePermission.FILE_READ);
        List<FileManifestEntry> manifest =
                fileReadable ? exports.fileManifest(workspaceId, fileActor, 0, MANIFEST_LIMIT) : List.of();
        boolean complete = fileReadable && manifest.size() == fileCounts.contentFiles();
        BusinessExport result =
                new BusinessExport(workspaceId, OffsetDateTime.now(clock), Map.copyOf(visible), manifest, complete);
        // 导出预览属于读取行为，记录读取成功审计
        audit.recordReadSuccess(
                AuditContext.actor(workspaceId, actorId, request), AuditAction.EXPORT_CREATE, "Workspace", workspaceId);
        return result;
    }
}
