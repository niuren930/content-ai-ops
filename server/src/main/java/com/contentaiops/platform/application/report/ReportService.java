package com.contentaiops.platform.application.report;

import static com.contentaiops.platform.domain.workspace.WorkspacePermission.*;

import com.contentaiops.platform.application.audit.*;
import com.contentaiops.platform.application.command.CommandIdempotencyService;
import com.contentaiops.platform.application.error.ApplicationExceptions.*;
import com.contentaiops.platform.application.pagination.*;
import com.contentaiops.platform.application.port.out.report.ReportRepository;
import com.contentaiops.platform.application.port.out.report.ReportRepository.*;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.command.CommandOperation;
import com.contentaiops.platform.domain.insights.*;
import com.contentaiops.platform.domain.insights.ReportJob.*;
import com.contentaiops.platform.domain.insights.ReportSnapshot.*;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

/** 处理报告预览、确认、历史重放和导出。 */
@Service
public class ReportService {
    /** 报告读写。 */
    private final ReportRepository data;
    /** 复核原范围。 */
    private final ReportAccess access;
    /** 取数和当前提示。 */
    private final ReportSources sources;
    /** 同键重放。 */
    private final CommandIdempotencyService commands;
    /** 操作审计。 */
    private final AuditService audit;
    /** 服务端时间。 */
    private final Clock clock;
    /** 注入处理报告预览、确认、历史重放和导出所需依赖。 */
    public ReportService(
            ReportRepository data,
            ReportAccess access,
            ReportSources sources,
            CommandIdempotencyService commands,
            AuditService audit,
            Clock clock) {
        this.data = data;
        this.access = access;
        this.sources = sources;
        this.commands = commands;
        this.audit = audit;
        this.clock = clock;
    }
    /** 预览只保留十分钟，确认后以版本形式保留。 */
    private static final int PREVIEW_MINUTES = 10;
    /** 可用模板与附加能力。
     * @param key 稳定模板键
     * @param title 模板名称
     * @param units 是否允许按单位限定
     * @param feedback 是否允许附带领取反馈汇总
     */
    public record Option(String key, String title, boolean units, boolean feedback) {}
    /** 预览与交付共用内容，只有预览附确认期限，只有成功版本附生成时间。
     * @param reportId 报告标识
     * @param versionId 版本标识，预览时用作一次性确认令牌
     * @param versionNo 确认序号
     * @param expiresAt 预览失效时间
     * @param generatedAt 实际完成时间
     * @param document 冻结内容
     * @param warning 当前失效或时点说明
     */
    public record View(
            UUID reportId,
            UUID versionId,
            Integer versionNo,
            OffsetDateTime expiresAt,
            OffsetDateTime generatedAt,
            Document document,
            String warning) {}
    /** 导出字节只供二进制响应，不参与进度序列化。
     * @param kind 文件格式
     * @param bytes 安全编码结果
     */
    public record Download(Kind kind, byte[] bytes) {}
    /** 根据当前账号展示模板。 */
    @Transactional(readOnly = true)
    public List<Option> templates(AuditContext c) {
        var m = access.member(c);
        var options = Arrays.stream(Template.values())
                .filter(t -> access.allowed(m, t))
                .map(t -> new Option(
                        t.key,
                        t.title,
                        t == Template.PRODUCTION && m.isAdministrator(),
                        t == Template.USAGE && m.broadRead(FEEDBACK_READ)))
                .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        if (m.allows(PLAN_READ))
            for (var t : access.templates(c.workspaceId())) options.add(new Option(t.key(), t.title(), false, false));
        return List.copyOf(options);
    }
    /** 服务端统一使用可注入时钟。 */
    private OffsetDateTime now() {
        return OffsetDateTime.now(clock);
    }
    /** 参数与所有贡献行在同一视图内冻结，服务端生成令牌，首版以令牌兼作报告标识。 */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public View preview(AuditContext c, UUID reportId, Parameters p) {
        var m = access.check(c, c.actorUserId(), p, false, List.of());
        if (reportId != null && !latest(c, reportId).template().equals(p.template())) throw new Conflict("重新生成时不能更换模板");
        access.requireEnabled(c, p.template());
        var snapshot = sources.freeze(c, m, p);
        var id = UUID.randomUUID();
        var report = reportId == null ? id : reportId;
        var expires = now().plusMinutes(PREVIEW_MINUTES);
        data.preview(new Snapshot(
                c.workspaceId(), id, c.actorUserId(), report, p.template(), access.encode(snapshot), expires, null));
        audit.recordSuccess(c, AuditAction.REPORT_PREVIEW, "ReportVersion", id);
        return new View(
                report,
                id,
                null,
                expires,
                null,
                snapshot.document(),
                sources.warning(c.workspaceId(), snapshot.document()));
    }
    /** 仅列出本人版本的排队元数据，不返回业务标题与数字。 */
    @Transactional(readOnly = true)
    public PageResult<Entry> list(AuditContext c, UUID report, PageRequest page) {
        access.member(c);
        return PageResult.fromFetched(
                data.list(c.workspaceId(), c.actorUserId(), report, page.offset(), page.fetchSize()), page);
    }
    /** 获取同一份报告的最新确认状态，包括未完成版本。 */
    @Transactional(readOnly = true)
    public Entry latest(AuditContext c, UUID report) {
        return list(c, report, new PageRequest(0, 1)).items().stream()
                .findFirst()
                .orElseThrow(() -> new NotFound("报告不存在"));
    }
    /** 令牌绑定本人和新建或重跑意图，同键重放也必须仍有读取资格。 */
    @Transactional
    public ReportJob submit(AuditContext c, UUID report, UUID token, UUID key) {
        var s = access.own(c, token);
        if (report == null ? !s.id().equals(s.reportId()) : !s.reportId().equals(report) || s.id().equals(report))
            throw new Conflict("确认令牌与报告不一致");
        var job = commands.execute(
                c.workspaceId(), c.actorUserId(), CommandOperation.REPORT_GENERATE, key, token, c.request(), () -> {
                    if (data.confirm(c.workspaceId(), token, now()) != 1) throw new Conflict("预览已确认或已过期，请查看目录或重新预览");
                    return enqueue(c, token, Kind.GENERATE);
                });
        access.requireFormat(c, access.open(c, s, false), Kind.GENERATE);
        return job(c, job);
    }
    /** 只有版本所有者可导出。 */
    @Transactional
    public ReportJob export(AuditContext c, UUID version, Kind kind, UUID key) {
        if (kind == null || kind == Kind.GENERATE) throw new BadRequest("请选择文件格式");
        var s = access.own(c, version);
        access.generated(s);
        var job = commands.execute(
                c.workspaceId(),
                c.actorUserId(),
                CommandOperation.REPORT_EXPORT,
                key,
                List.of(version, kind),
                c.request(),
                () -> enqueue(c, version, kind));
        access.requireFormat(c, access.open(c, s, true), kind);
        return job(c, job);
    }
    /** 在幂等回执提交之前创建作业。 */
    private UUID enqueue(AuditContext c, UUID version, Kind kind) {
        var id = UUID.randomUUID();
        data.enqueue(c.workspaceId(), c.actorUserId(), id, version, kind, now());
        audit.recordSuccess(
                c, kind == Kind.GENERATE ? AuditAction.REPORT_GENERATE : AuditAction.REPORT_EXPORT, "ReportJob", id);
        return id;
    }
    /** 仅本人可查看作业状态。 */
    @Transactional(readOnly = true)
    public ReportJob job(AuditContext c, UUID id) {
        access.member(c);
        return data.job(c.workspaceId(), c.actorUserId(), id).orElseThrow(() -> new NotFound("作业不存在"));
    }
    /** 失败后沿用原请求、版本和文件格式。 */
    @Transactional
    public ReportJob retry(AuditContext c, UUID id) {
        var job = job(c, id);
        access.requireFormat(
                c, access.open(c, access.own(c, job.versionId()), job.kind() != Kind.GENERATE), job.kind());
        if (!job.retryable() || data.retry(c.workspaceId(), id, job.attempt()) != 1) throw new Conflict("只有失败作业可重试");
        audit.recordSuccess(c, AuditAction.REPORT_RETRY, "ReportJob", id);
        return job(c, id);
    }
    /** 只向当前有权的本人交付已生成的文件。 */
    @Transactional
    public Download download(AuditContext c, UUID id) {
        var j = job(c, id);
        if (j.kind() == Kind.GENERATE || j.status() != Status.SUCCEEDED) throw new Conflict("文件尚不可用");
        access.requireFormat(c, access.open(c, access.own(c, j.versionId()), true), j.kind());
        var bytes = data.content(c.workspaceId(), id, c.actorUserId());
        audit.recordSuccess(c, AuditAction.REPORT_DOWNLOAD, "ReportJob", id);
        return new Download(j.kind(), bytes.content());
    }
    /** 从已确认原版中重放，不调用业务聚合。 */
    @Transactional
    public View read(AuditContext c, UUID version) {
        return view(c, access.own(c, version), false);
    }
    /** 分享与本人查看都先复核全部贡献行和生成状态。 */
    View view(AuditContext c, Snapshot s, boolean shared) {
        var d = access.open(c, s, shared);
        var j = access.generated(s);
        audit.recordSuccess(c, AuditAction.REPORT_READ, "ReportVersion", s.id());
        return new View(
                s.reportId(), s.id(), s.versionNo(), null, j.finishedAt(), d, sources.warning(c.workspaceId(), d));
    }
}
