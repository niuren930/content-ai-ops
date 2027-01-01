package com.contentaiops.platform.application.report;

import com.contentaiops.platform.application.audit.*;
import com.contentaiops.platform.application.command.CommandIdempotencyService;
import com.contentaiops.platform.application.error.ApplicationExceptions.*;
import com.contentaiops.platform.application.pagination.*;
import com.contentaiops.platform.application.port.out.report.ReportRepository;
import com.contentaiops.platform.application.port.out.report.ReportRepository.*;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.command.CommandOperation;
import com.contentaiops.platform.domain.insights.ReportJob.*;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

/** 管理单版本定向分享与问题处置。 */
@Service
public class ReportSharing {
    /** 在成员和范围锁内先鉴权，再创建或重放授权。 */
    private final WorkspaceRepository spaces;
    /** 报告读写。 */
    private final ReportRepository data;
    /** 复核原范围。 */
    private final ReportAccess access;
    /** 同键重放。 */
    private final CommandIdempotencyService commands;
    /** 操作审计。 */
    private final AuditService audit;
    /** 服务端时间。 */
    private final Clock clock;
    /** 重放成功版本。 */
    private final ReportService reports;
    /** 注入管理单版本定向分享与问题处置所需依赖。 */
    public ReportSharing(
            WorkspaceRepository spaces,
            ReportRepository data,
            ReportAccess access,
            CommandIdempotencyService commands,
            AuditService audit,
            Clock clock,
            ReportService reports) {
        this.spaces = spaces;
        this.data = data;
        this.access = access;
        this.commands = commands;
        this.audit = audit;
        this.clock = clock;
        this.reports = reports;
    }
    /** 创建时和打开时都验证双方，不允许通过分享获得导出资格。 */
    @Transactional
    public Share send(AuditContext c, UUID version, String username, OffsetDateTime expires, UUID key) {
        var row = access.own(c, version);
        access.generated(row);
        var to = access.recipient(c, username);
        var ws = c.workspaceId();
        // 非本空间账号统一拒绝，避免先触发成员外键冲突而暴露账号存在性。
        spaces.lockQualification(ws);
        access.open(c, row, true, to);
        var id = commands.execute(
                ws,
                c.actorUserId(),
                CommandOperation.REPORT_SHARE,
                key,
                List.of(version, to, expires.toInstant()),
                c.request(),
                () -> {
                    if (!expires.isAfter(OffsetDateTime.now(clock))) throw new BadRequest("请选择未来的截止时间");
                    var link = UUID.randomUUID();
                    data.share(ws, link, version, to, expires);
                    audit.recordSuccess(c, AuditAction.REPORT_SHARE, "ReportShare", link);
                    return link;
                });
        return link(c, id);
    }
    /** 本人收到的有效分享，或本人某一版本的授权状态。保留撤销能力，即使来源权限已收回。 */
    @Transactional(readOnly = true)
    public PageResult<Share> list(AuditContext c, UUID version, PageRequest page) {
        if (version == null) access.member(c);
        else access.own(c, version);
        return PageResult.fromFetched(
                data.shares(
                        c.workspaceId(),
                        version,
                        c.actorUserId(),
                        OffsetDateTime.now(clock),
                        page.offset(),
                        page.fetchSize()),
                page);
    }
    /** 防止跨空间访问。 */
    private Share link(AuditContext c, UUID id) {
        access.member(c);
        return data.link(c.workspaceId(), id).orElseThrow(() -> new NotFound("分享不存在"));
    }
    /** 仅指定收件人可打开，过期或撤销不返回任何冻结字段。 */
    @Transactional
    public ReportService.View open(AuditContext c, UUID id) {
        var share = link(c, id);
        if (!share.recipientId().equals(c.actorUserId()) || !share.active(OffsetDateTime.now(clock)))
            throw access.denied(c);
        return reports.view(c, data.snapshot(c.workspaceId(), share.versionId()).orElseThrow(), true);
    }
    /** 创建者始终可撤销本人的分享。 */
    @Transactional
    public UUID revoke(AuditContext c, UUID id) {
        var share = link(c, id);
        access.own(c, share.versionId());
        data.revoke(c.workspaceId(), id, OffsetDateTime.now(clock));
        audit.recordSuccess(c, AuditAction.REPORT_REVOKE, "ReportShare", id);
        return id;
    }
    /** 反馈按分享隔离，只允许收件人标记或创建者处理待核对项。 */
    @Transactional
    public Share feedback(AuditContext c, UUID id, Feedback next) {
        var s = link(c, id);
        var owner = !s.recipientId().equals(c.actorUserId());
        if (owner) access.open(c, access.own(c, s.versionId()), true);
        else open(c, id);
        if (!next.accepts(owner, s.feedback())
                || data.feedback(c.workspaceId(), id, s.feedback(), next, OffsetDateTime.now(clock)) != 1)
            throw new Conflict("分享已失效或反馈状态已改变");
        audit.recordSuccess(c, AuditAction.REPORT_FEEDBACK, "ReportShare", id);
        return link(c, id);
    }
}
