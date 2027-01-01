package com.contentaiops.platform.application.report;

import com.contentaiops.platform.application.audit.*;
import com.contentaiops.platform.application.distribution.ClaimApplicationService;
import com.contentaiops.platform.application.error.ApplicationExceptions.*;
import com.contentaiops.platform.application.pagination.*;
import com.contentaiops.platform.application.planning.PlanningApplicationService;
import com.contentaiops.platform.application.port.out.distribution.DistributionRepository;
import com.contentaiops.platform.application.port.out.report.ReportRepository;
import com.contentaiops.platform.application.port.out.workorder.ProductionFacts;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workorder.ProductionService;
import com.contentaiops.platform.application.workspace.*;
import com.contentaiops.platform.domain.distribution.ReleaseStatus;
import com.contentaiops.platform.domain.insights.*;
import com.contentaiops.platform.domain.insights.ReportSnapshot.*;
import com.contentaiops.platform.domain.workspace.*;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** 复用三个业务窗口冻结事实，生成及重放均不重新计算数字。 */
@Service
public class ReportSources {
    /** 新行业报告要求原口径仍可执行，已确认报告只按快照重放。 */
    private final com.contentaiops.platform.application.extension.CoverageExtensions industry;
    /** 计划与最近一次覆盖。 */
    private final PlanningApplicationService planning;
    /** 制作指标。 */
    private final ProductionService production;
    /** 全部制作证据。 */
    private final ProductionFacts facts;
    /** 使用统计。 */
    private final ClaimApplicationService claims;
    /** 清单修订和失效状态。 */
    private final DistributionRepository releases;
    /** 组织与责任人。 */
    private final WorkspaceRepository spaces;
    /** 清单处置汇总。 */
    private final ReportRepository reports;
    /** 当前时间。 */
    private final Clock clock;
    /** 注入复用三个业务窗口冻结事实，生成及重放均不重新计算数字所需依赖。 */
    public ReportSources(
            PlanningApplicationService planning,
            ProductionService production,
            ProductionFacts facts,
            ClaimApplicationService claims,
            DistributionRepository releases,
            WorkspaceRepository spaces,
            ReportRepository reports,
            Clock clock,
            com.contentaiops.platform.application.extension.CoverageExtensions industry) {
        this.industry = industry;
        this.planning = planning;
        this.production = production;
        this.facts = facts;
        this.claims = claims;
        this.releases = releases;
        this.spaces = spaces;
        this.reports = reports;
        this.clock = clock;
    }
    /** 由预览用例的一次可重复读事务提供一致视图。 */
    ReportSnapshot freeze(AuditContext c, WorkspaceMembership member, Parameters p) {
        if (ReportSnapshot.industry(p.template())) return industryReport(c, p);
        return switch (Template.of(p.template())) {
            case READINESS -> readiness(c, p);
            case PRODUCTION -> production(c, member, p);
            case USAGE -> usage(c, p);
        };
    }
    /** 当前提示与冻结内容独立，不覆盖历史结论。 */
    String warning(UUID ws, Document d) {
        var p = d.parameters();
        return switch (Template.of(p.template())) {
            case READINESS -> planning.outdated(ws, p.sourceId(), d.batchId()) ? "覆盖批次已过时，请重新计算覆盖。" : null;
            case PRODUCTION -> "按观察时刻统计，后续改派、审核和到期不会更新本版。";
            case USAGE -> {
                var release = releases.findRelease(ws, p.sourceId()).orElseThrow(() -> new NotFound("清单不存在"));
                var rev = releases.findRevision(ws, p.sourceId(), release.currentRevisionNo())
                        .orElseThrow();
                yield release.status() != ReleaseStatus.OPEN
                                || !rev.id().equals(d.batchId())
                                || !rev.openUntil().isAfter(OffsetDateTime.now(clock))
                        ? "本版清单当前未开放，仅供历史核对。"
                        : null;
            }
        };
    }
    /** 报告和附件共用中文原因，排除记录按本批规则解释。 */
    private String reason(com.contentaiops.platform.domain.planning.CoverageReason reason) {
        return switch (reason) {
            case INDUSTRY_MISMATCH -> "行业规则不符";
            case INDUSTRY_REVIEW -> "行业证据待核验";
            case TYPE_MISMATCH -> "类型不符";
            case FIELD_MISMATCH -> "业务字段缺失或不匹配";
            case REVIEW_RULE_MISMATCH -> "未满足附加审核要求";
            case ALREADY_ALLOCATED -> "已分配给其他需求";
            case ASSET_WITHDRAWN -> "资产已撤回";
            case VERSION_NOT_PUBLISHED -> "版本未入库";
            case VERSION_NOT_CURRENT -> "非当前正式版";
            case LICENSE_NOT_VERIFIED -> "许可未核验";
            case LICENSE_SCOPE_MISMATCH -> "许可范围不符";
            case LICENSE_PERIOD_MISMATCH -> "许可期限不覆盖";
            case FILE_NOT_READY -> "文件未就绪";
            case DUPLICATE_CONTENT -> "同内容去重";
            case CAPACITY_EXCEEDED -> "超过目标数量";
        };
    }
    /** 只取明确选定的原批次与代次，模板和指标从同一份冻结快照读取。 */
    private ReportSnapshot industryReport(AuditContext c, Parameters p) {
        var data = planning.insights(c.workspaceId(), p.sourceId(), p.runId(), c.actorUserId(), c.request());
        var snapshot = data.snapshots().stream()
                .filter(s -> s.epoch() == p.bindingEpoch()
                        && s.policy().templates().stream().anyMatch(t -> t.key().equals(p.template())))
                .findFirst()
                .orElseThrow(() -> new Conflict("原批次没有该行业模板或配置代次，请核对所选批次"));
        industry.requirePolicy(c.workspaceId(), snapshot);
        var template = snapshot.policy().templates().stream()
                .filter(t -> t.key().equals(p.template()))
                .findFirst()
                .orElseThrow();
        var figures = new ArrayList<Figure>();
        for (String key : template.metrics()) {
            var formula = snapshot.policy().formulas().stream()
                    .filter(f -> f.key().equals(key))
                    .findFirst()
                    .orElseThrow();
            var value = snapshot.totals().stream()
                    .filter(m -> m.key().equals(key))
                    .findFirst()
                    .orElseThrow();
            figures.add(new Figure(formula.label(), formula.unit(), value));
        }
        var notes = new ArrayList<String>();
        notes.add("按本配置的必需需求统计，缺件与合格待上架分别列出。入选版本跨需求去重，比例按原始数量汇总。");
        if (snapshot.groups().isEmpty()) notes.add("该口径下没有必需需求，指标无值。");
        var rows = new ArrayList<Row>();
        if (p.details()) {
            var evidence = data.evidence().stream()
                    .collect(Collectors.toMap(PlanningApplicationService.Contribution::revisionId, r -> r));
            for (var group : snapshot.groups()) {
                var label = snapshot.policy().dimensions().entrySet().stream()
                        .map(e -> e.getValue() + " " + group.values().getOrDefault(e.getKey(), "未指定"))
                        .collect(Collectors.joining(" · "));
                for (var revision : group.revisionIds()) {
                    var line = evidence.get(revision);
                    var exclusions = line.exclusions().stream()
                            .map(x -> reason(x.reason()) + " × " + x.count())
                            .collect(Collectors.joining("、"));
                    rows.add(new Row(
                            revision,
                            line.title(),
                            (label.isEmpty() ? "" : label + " · ") + "需要 " + line.required() + " 份，符合 "
                                    + line.eligible() + " 份，缺件 " + line.missing() + " 份，待上架 " + line.pending()
                                    + " 份，已就绪 " + line.ready() + " 份"
                                    + (exclusions.isEmpty() ? "" : " · 排除原因 " + exclusions)));
                }
            }
        }
        var scope = snapshot.name() + " · 计划第 " + data.planRevision() + " 版 · 覆盖第 " + data.runNumber() + " 批 · 配置第 "
                + snapshot.epoch() + " 版 · 规则 v" + snapshot.behavior() + " · 输入水位 " + data.inputEpoch() + " · "
                + data.timezone();
        return new ReportSnapshot(
                new Document(
                        p,
                        snapshot.behavior(),
                        template.title(),
                        data.asOf(),
                        data.runId(),
                        scope,
                        notes,
                        figures,
                        rows,
                        template.exports()),
                List.of());
    }
    /** 批次与截止台账分别留存证据。 */
    private ReportSnapshot readiness(AuditContext c, Parameters p) {
        var v = planning.latestCoverage(c.workspaceId(), p.sourceId(), c.actorUserId(), c.request());
        var run = v.run();
        if (run == null) throw new Conflict("请先计算该计划的覆盖情况");
        var plan = run.planSnapshot();
        var m = v.metrics();
        var due = m.all();
        var rows = new ArrayList<Row>();
        if (p.details()) {
            for (var line : v.lines()) {
                var reasons = line.exclusions().stream()
                        .map(x -> reason(x.reason()) + " × " + x.count())
                        .collect(Collectors.joining("、"));
                rows.add(new Row(
                        line.requirementRevisionId(),
                        line.title(),
                        (line.required() ? "必需" : "可选") + " · 需要 " + line.requiredQuantity() + " 份，符合 "
                                + line.eligibleQuantity() + " 份，缺件 " + line.missingQuantity() + " 份，"
                                + (m.readiness().value() == null ? "渠道准备未知" : "已就绪 " + line.readyQuantity() + " 份")
                                + (reasons.isEmpty() ? "" : " · 排除原因 " + reasons)));
            }
            for (var row : v.deadlines())
                rows.add(new Row(
                        row.requirementRevisionId(),
                        "截止台账 · " + row.stableKey(),
                        row.deadlineAt() + " · "
                                + (row.afterBaseline()
                                        ? "基线后新增"
                                        : switch (row.status()) {
                                            case "VERIFIED" -> "已核验";
                                            case "PENDING" -> "待留档";
                                            default -> "待核验";
                                        })
                                + " · 就绪 "
                                + Objects.toString(row.readyQuantity(), "未知") + " / " + row.requiredQuantity()
                                + (row.evidenceRunId() == null ? "" : " · 批次 " + row.evidenceRunId())));
        }
        var owner = spaces.findUserDisplayNames(c.workspaceId(), List.of(plan.ownerId()))
                .getOrDefault(plan.ownerId(), plan.ownerId().toString());
        var scope = plan.audience() + " · " + plan.channel() + " · 计划修订 " + run.planRevisionNo() + " · 覆盖批次 "
                + run.runNumber() + " · " + run.asOf() + " · 规则 " + run.rulesVersion();
        var notes = List.of(
                "计划负责人 · " + owner,
                "已到截止 " + due.due() + " 项，待核验 " + due.unverified() + " 项，未到截止 " + due.upcoming() + " 项，基线后新增 "
                        + due.added() + " 项。",
                v.stale() ? "预览时批次已经过时。" : "预览时批次有效。",
                "覆盖和准备按批次必需份数统计，按期准备仅取截止时的基线证据。");
        return new ReportSnapshot(
                new Document(
                        p,
                        1,
                        "内容准备 · " + plan.title(),
                        due.window().observedAt(),
                        run.id(),
                        scope,
                        notes,
                        List.of(
                                new Figure("有效覆盖率", "份", m.coverage()),
                                new Figure("渠道准备率", "份", m.readiness()),
                                new Figure("按期准备率", "份", due.onTime()),
                                new Figure("未就绪必需项", "项", m.gapItems()),
                                new Figure("未就绪份数", "份", m.gapUnits())),
                        rows),
                List.of());
    }
    /** 截止与首审可以落在不同周期，同一任务只保存一次，权限覆盖两队列的并集。 */
    private ReportSnapshot production(AuditContext c, WorkspaceMembership member, Parameters p) {
        var ws = c.workspaceId();
        var actor = c.actorUserId();
        var r = production.report(
                ws,
                p.period(),
                ProductionFacts.Focus.DELIVERY,
                p.typeCode(),
                new PageRequest(0, 1),
                actor,
                c.request(),
                p.unitId());
        var w = r.window();
        var scope =
                new ProductionFacts.Scope(ws, actor, ContentScope.workOrderScope(member), w, p.unitId(), p.typeCode());
        var orders = new LinkedHashMap<UUID, ProductionFacts.Evidence>();
        for (var focus : List.of(ProductionFacts.Focus.DELIVERY, ProductionFacts.Focus.FIRST_REVIEW)) {
            for (var order : facts.evidence(scope, focus, 0, ReportSnapshot.MAX_ROWS + 1))
                orders.put(order.id(), order);
        }
        var unit = p.unitId() == null
                ? "全部组织"
                : spaces.unit(ws, p.unitId())
                        .orElseThrow(() -> new NotFound("组织不存在"))
                        .name();
        var range = (r.restricted() ? "创建者可见单据" : "全空间") + " · " + unit + "（按观察时制作人归属） · "
                + Objects.toString(p.typeCode(), "全部类型") + " · "
                + (w.from() == null ? "全部时间" : w.from() + " 至 " + w.until() + "（不含）") + " · " + w.timezone();
        var notes = List.of(
                "应交 " + r.delivery().denominator() + " 单，按时 " + r.delivery().numerator() + " 单，迟交 " + r.late()
                        + " 单，逾期未交 " + r.overdue() + " 单，未到期未交 " + r.upcoming() + " 单。",
                "首审 " + r.firstPass().denominator() + " 单，退回 " + r.rework().numerator() + " 次，仍在制作或复审 " + r.inProgress()
                        + " 单。",
                "按原截止统计非取消单的最终通过稿，首审与返工按首次审核时间入组。");
        var rows = new ArrayList<Row>();
        if (p.details())
            for (var o : orders.values()) {
                var review = o.firstReviewedAt() == null
                        ? "暂无首审"
                        : "首审 " + o.firstReviewedAt() + (Boolean.TRUE.equals(o.firstPassed()) ? " 通过" : " 退回")
                                + (w.contains(o.firstReviewedAt()) ? "（计入）" : "（窗口外）") + " · 退回 " + o.returns() + " 次";
                rows.add(new Row(
                        o.id(),
                        o.title(),
                        o.typeCode() + " · "
                                + switch (o.status()) {
                                    case UNASSIGNED -> "未分派";
                                    case ASSIGNED -> "待接单";
                                    case IN_PROGRESS -> "制作中";
                                    case IN_REVIEW -> "审核中";
                                    case CHANGES_REQUESTED -> "退回修订";
                                    case APPROVED -> "已通过";
                                    case CANCELLED -> "已取消";
                                    case PUBLISHED -> "已发布";
                                } + " · 截止 " + o.dueAt() + " · 通过稿提交 "
                                + Objects.toString(o.approvedSubmissionAt(), "暂无") + " · " + review));
            }
        return new ReportSnapshot(
                new Document(
                        p,
                        1,
                        Template.PRODUCTION.title,
                        w.observedAt(),
                        null,
                        range,
                        notes,
                        List.of(
                                new Figure("按期合格交付率", "单", r.delivery()),
                                new Figure("首审通过率", "单", r.firstPass()),
                                new Figure("平均返工", "单", r.rework())),
                        rows),
                List.copyOf(orders.keySet()));
    }
    /** 使用统计仅基于应领快照和平台事件，未采集时绝不推断真实使用。 */
    private ReportSnapshot usage(AuditContext c, Parameters p) {
        var ws = c.workspaceId();
        var r = claims.usage(ws, p.sourceId(), c.actorUserId(), c.request());
        var rev = releases.findRevision(ws, p.sourceId(), r.revisionNo()).orElseThrow();
        var notes = new ArrayList<String>();
        if (r.capturedAt() == null) notes.add("没有开放名单，领取、下载与使用人数未知。");
        else
            notes.add("应领名单冻结于 " + r.capturedAt() + "，共 " + r.claimRate().denominator() + " 人。至少领一项 "
                    + r.claimRate().numerator() + " 人，下载 " + r.downloaded() + " 人，确认使用 "
                    + r.useRate().numerator() + " 人。整包领齐 " + r.complete() + " 人，全部确认 " + r.allConfirmed() + " 人。");
        notes.add("按应领人员去重，平台外使用未采集。下载不代表确认使用。");
        if (p.feedback()) {
            var f = reports.counts(ws, rev.id());
            notes.add("本修订领取反馈 " + f.total() + " 条，已关闭 " + f.closed() + " 条，不采纳 " + f.rejected() + " 条，待处理 "
                    + (f.total() - f.closed() - f.rejected()) + " 条。");
        }
        var rows = new ArrayList<Row>();
        if (p.details())
            for (var i : r.items())
                rows.add(new Row(
                        i.itemId(),
                        i.title(),
                        "领取 " + i.claimed() + " 人，下载 " + i.downloaded() + " 人，确认使用 " + i.confirmed() + " 人"));
        return new ReportSnapshot(
                new Document(
                        p,
                        1,
                        "清单使用 · " + rev.title(),
                        r.observedAt(),
                        rev.id(),
                        rev.audience() + " · " + rev.channel() + " · 修订 " + rev.revisionNo() + " · 开放 " + rev.openFrom()
                                + " 至 " + rev.openUntil() + "（不含） · " + rev.timezone(),
                        notes,
                        List.of(new Figure("领取率", "人", r.claimRate()), new Figure("确认使用率", "人", r.useRate())),
                        rows),
                List.of());
    }
}
