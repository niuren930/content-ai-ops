package com.contentaiops.platform.domain.planning;

import com.contentaiops.platform.domain.insights.*;
import java.time.OffsetDateTime;
import java.util.*;

/** 批次覆盖、渠道准备与历史履约分开计算，迟到补充的内容不能改写原考核。
 * @param coverage 本批内容有效覆盖率
 * @param readiness 本批渠道准备率
 * @param gapItems 未就绪必需需求数
 * @param gapUnits 未就绪必需份数
 * @param all 全计划原始基线履约
 * @param week 按计划时区划定本周的基线履约
 */
public record ReadinessMetrics(
        Metric coverage, Metric readiness, Metric gapItems, Metric gapUnits, DeadlineResult all, DeadlineResult week) {
    /** 截止履约的独立分母。
     * @param window 按原始备齐截止时刻选择的范围
     * @param due 已到截止的基线项数
     * @param upcoming 未到截止的基线项数
     * @param unverified 已到截止但缺少有效证据的项数
     * @param added 窗口内基线后新增项数，单列且不计入分母
     * @param onTime 按期准备率，存在任一待核验项时不报部分结果
     */
    public record DeadlineResult(
            MetricPeriod.Window window, int due, int upcoming, int unverified, int added, Metric onTime) {}
    /** 只使用批次内的冻结数量，过时标记由上层独立保留。 */
    public static ReadinessMetrics calculate(
            CoverageRun run,
            List<CoverageLine> lines,
            List<DeadlineSnapshot> deadlines,
            String timezone,
            OffsetDateTime now) {
        var all = deadlines(deadlines, MetricPeriod.ALL.at(now, timezone));
        var week = deadlines(deadlines, MetricPeriod.THIS_WEEK.at(now, timezone));
        var summary = run == null ? null : run.summary();
        String reason = run == null
                ? "NOT_CALCULATED"
                : run.status() != CoverageRunStatus.COMPLETED
                        ? "FAILED"
                        : summary.requiredQuantity() == 0 ? "NO_REQUIRED" : null;
        Metric coverage = reason == null
                ? Metric.percent("core.coverage_rate", summary.eligibleQuantity(), summary.requiredQuantity())
                : Metric.unavailable("core.coverage_rate", "PERCENT", reason);
        if (reason == null && !"READY".equals(run.channelReadinessStatus())) reason = "NOT_CONNECTED";
        if (reason != null)
            return new ReadinessMetrics(
                    coverage,
                    Metric.unavailable("core.readiness_rate", "PERCENT", reason),
                    Metric.unavailable("core.gap_items", "COUNT", reason),
                    Metric.unavailable("core.gap_units", "COUNT", reason),
                    all,
                    week);
        long items = lines.stream()
                .filter(l -> l.required() && l.readyQuantity() < l.requiredQuantity())
                .map(CoverageLine::stableKey)
                .distinct()
                .count();
        return new ReadinessMetrics(
                coverage,
                Metric.percent("core.readiness_rate", summary.readyQuantity(), summary.requiredQuantity()),
                Metric.count("core.gap_items", items),
                Metric.count("core.gap_units", summary.requiredQuantity() - summary.readyQuantity()),
                all,
                week);
    }
    /** 即使冻结任务尚未运行，已经到期的待处理项也必须阻断整个窗口的比率。 */
    public static DeadlineResult deadlines(List<DeadlineSnapshot> records, MetricPeriod.Window window) {
        int due = 0, upcoming = 0, unverified = 0, added = 0;
        long ready = 0, required = 0;
        for (var row : records) {
            if (!window.contains(row.deadlineAt())) continue;
            if (row.afterBaseline()) {
                added++;
                continue;
            }
            if (row.deadlineAt().isAfter(window.observedAt())) {
                upcoming++;
                continue;
            }
            due++;
            if (!"VERIFIED".equals(row.status())
                    || row.readyQuantity() == null
                    || row.evidenceRunId() == null
                    || row.frozenAt() == null) {
                unverified++;
                continue;
            }
            required += row.requiredQuantity();
            ready += row.readyQuantity();
        }
        String reason = unverified > 0 ? "UNVERIFIED" : due == 0 ? (upcoming > 0 ? "NOT_DUE" : "NO_BASELINE") : null;
        var metric = reason == null
                ? Metric.percent("core.ontime_rate", ready, required)
                : Metric.unavailable("core.ontime_rate", "PERCENT", reason);
        return new DeadlineResult(window, due, upcoming, unverified, added, metric);
    }
}
