package com.contentaiops.platform.application.report;

import static com.contentaiops.platform.domain.workspace.WorkspacePermission.*;

import com.contentaiops.platform.application.audit.*;
import com.contentaiops.platform.application.error.ApplicationExceptions.*;
import com.contentaiops.platform.application.port.out.identity.UserAccountRepository;
import com.contentaiops.platform.application.port.out.report.ReportRepository;
import com.contentaiops.platform.application.port.out.report.ReportRepository.*;
import com.contentaiops.platform.application.workspace.*;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.insights.*;
import com.contentaiops.platform.domain.insights.ReportJob.*;
import com.contentaiops.platform.domain.insights.ReportSnapshot.*;
import com.contentaiops.platform.domain.workspace.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.springframework.stereotype.Service;

/** 按原业务读取范围复核整个报告。 */
@Service
public class ReportAccess {
    /** 行业模板由当前空间启用状态决定，历史本人只读不依赖插件。 */
    private final com.contentaiops.platform.application.extension.CoverageExtensions industry;
    /** 空间成员资格。 */
    private final WorkspaceAccessService access;
    /** 当前账号状态。 */
    private final UserAccountRepository accounts;
    /** 快照与任务范围。 */
    private final ReportRepository data;
    /** 快照编解码。 */
    private final ObjectMapper json;
    /** 拒绝记录。 */
    private final AuditService audit;
    /** 注入按原业务读取范围复核整个报告所需依赖。 */
    public ReportAccess(
            WorkspaceAccessService access,
            UserAccountRepository accounts,
            ReportRepository data,
            ObjectMapper json,
            AuditService audit,
            com.contentaiops.platform.application.extension.CoverageExtensions industry) {
        this.industry = industry;
        this.access = access;
        this.accounts = accounts;
        this.data = data;
        this.json = json;
        this.audit = audit;
    }
    /** 后台和分享还需验证非会话主体是否仍可登录。 */
    WorkspaceMembership member(AuditContext c) {
        return access.requireMembership(c.workspaceId(), c.actorUserId(), c.request())
                .membership();
    }
    /** 菜单与实际操作共用业务权限判定。 */
    boolean allowed(WorkspaceMembership m, Template template) {
        return switch (template) {
            case READINESS -> m.allows(PLAN_READ);
            case PRODUCTION -> m.allows(WORK_ORDER_READ);
            case USAGE -> m.broadRead(RELEASE_READ) && m.broadRead(CLAIM_READ);
        };
    }
    /** 只在已核准的空间目录中选择模板。 */
    List<com.contentaiops.platform.domain.planning.IndustrySnapshot.Template> templates(UUID ws) {
        return industry.templates(ws);
    }
    /** 预览、确认、后台生成与导出必须复核启用状态。原版允许本人只读。 */
    void requireEnabled(AuditContext c, String key) {
        if (ReportSnapshot.industry(key)
                && templates(c.workspaceId()).stream().noneMatch(t -> t.key().equals(key)))
            throw new Conflict("本空间未启用该行业报告，请联系管理员核对配置");
    }
    /** 每次生成文件、下载或重试都按原报告限制格式。 */
    void requireFormat(AuditContext c, Document document, Kind kind) {
        requireEnabled(c, document.parameters().template());
        if (kind != Kind.GENERATE
                && document.exports() != null
                && !document.exports().contains(kind.name())) throw denied(c);
    }
    /** 目录权限和反馈权限只在选中对应参数时要求。 */
    WorkspaceMembership check(AuditContext c, UUID user, Parameters p, boolean export, List<UUID> orders) {
        var m = access.findMembership(c.workspaceId(), user).orElse(null);
        if (m == null
                || !allowed(m, Template.of(p.template()))
                || !accounts.findById(user).map(a -> a.isActive()).orElse(false)
                || export && !m.allows(EXPORT_DATA)
                || p.unitId() != null && !m.isAdministrator()
                || p.feedback() && !m.broadRead(FEEDBACK_READ)
                || !orders.isEmpty()
                        && data.visible(c.workspaceId(), user, ContentScope.workOrderScope(m), orders)
                                != orders.size()) {
            throw denied(c);
        }
        return m;
    }
    /** 不暴露具体哪位成员缺少哪项范围。 */
    Forbidden denied(AuditContext c) {
        audit.recordDenied(c, AuditAction.REPORT_READ, "Workspace", c.workspaceId());
        return new Forbidden("当前权限不足以查看或交付整份报告，请按更小范围重新生成");
    }
    /** 只返回本人的原始记录。 */
    Snapshot own(AuditContext c, UUID id) {
        member(c);
        return data.snapshot(c.workspaceId(), id)
                .filter(s -> s.ownerId().equals(c.actorUserId()))
                .orElseThrow(() -> new NotFound("报告版本不存在"));
    }
    /** 查看和导出前核对创建者，收件人不能借用创建者的权限。 */
    Document open(AuditContext c, Snapshot row, boolean export) {
        return open(c, row, export, c.actorUserId());
    }
    /** 代收件人核对可见性时，拒绝审计仍记录真实发起人。 */
    Document open(AuditContext c, Snapshot row, boolean export, UUID reader) {
        try {
            var snapshot = json.readValue(row.payload(), ReportSnapshot.class);
            var p = snapshot.document().parameters();
            check(c, row.ownerId(), p, export, snapshot.orders());
            if (!reader.equals(row.ownerId())) check(c, reader, p, false, snapshot.orders());
            if (export || !reader.equals(row.ownerId())) requireEnabled(c, p.template());
            return snapshot.document();
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("无法读取原报告快照");
        }
    }
    /** 保存展示内容和单独的授权依据，不把内部任务集合交给浏览器。 */
    String encode(ReportSnapshot snapshot) {
        try {
            return json.writeValueAsString(snapshot);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("无法保存原报告快照");
        }
    }
    /** 未成功版本不可交付。 */
    ReportJob generated(Snapshot row) {
        return data.generation(row.workspaceId(), row.id())
                .filter(j -> j.status() == Status.SUCCEEDED)
                .orElseThrow(() -> new Conflict("报告尚未生成成功"));
    }
    /** 解析明确指定的站内账号，查无此人和无权限返回相同提示。 */
    UUID recipient(AuditContext c, String username) {
        return accounts.findByUsername(username.strip().toLowerCase(Locale.ROOT))
                .filter(a -> a.isActive() && !a.id().equals(c.actorUserId()))
                .orElseThrow(() -> denied(c))
                .id();
    }
}
