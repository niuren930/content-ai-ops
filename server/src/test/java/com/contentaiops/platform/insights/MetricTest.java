package com.contentaiops.platform.insights;

import static org.assertj.core.api.Assertions.*;

import com.contentaiops.platform.domain.insights.*;
import com.contentaiops.platform.domain.planning.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;

/** 指标先汇总再相除，验证无样本、自然周和不可补造的截止证据。 */
class MetricTest {
    /** 固定夏令时切换日，用空间时区解释时间窗口。 */
    private final OffsetDateTime now = OffsetDateTime.parse("2026-03-08T20:00:00Z");
    /** 使用冻结目标，未核实项不能提供就绪份数和证明批次。 */
    private DeadlineSnapshot row(int target, Integer ready, boolean added, OffsetDateTime deadline) {
        return new DeadlineSnapshot(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "key",
                target,
                deadline,
                added,
                ready == null ? "PENDING" : "VERIFIED",
                ready,
                ready == null ? null : UUID.randomUUID(),
                ready == null ? null : now);
    }
    /** 夏令时的第一周为 167 小时，不能用固定毫秒数；左端包含右端排除。 */
    @Test
    void periodUsesWorkspaceCalendar() {
        var week = MetricPeriod.THIS_WEEK.at(now, "America/New_York");
        assertThat(Duration.between(week.from(), week.until()).toHours()).isEqualTo(167);
        assertThat(week.contains(week.from())).isTrue();
        assertThat(week.contains(week.until())).isFalse();
        assertThat(MetricPeriod.LAST_WEEK.at(now, "America/New_York").until()).isEqualTo(week.from());
        assertThat(MetricPeriod.LAST_30_DAYS.at(now, "UTC").from().toLocalDate())
                .isEqualTo(now.toLocalDate().minusDays(29));
    }
    /** 未到截止和后增分列，即使有一项已就绪，其他到期项缺证据也不报百分比。 */
    @Test
    void usesOnlyVerifiableDueBaseline() {
        var range = MetricPeriod.THIS_WEEK.at(now, "UTC");
        var records = List.of(
                row(1, 1, false, now),
                row(2, 0, false, now.minusHours(2)),
                row(99, null, true, now),
                row(7, null, false, now.plusHours(1)),
                row(7, null, false, range.until()));
        var totals = ReadinessMetrics.deadlines(records, range);
        assertThat(totals.due()).isEqualTo(2);
        assertThat(totals.upcoming()).isOne();
        assertThat(totals.added()).isOne();
        assertThat(totals.onTime().value()).isEqualByComparingTo("33.3");
        var pending = new ArrayList<>(records);
        pending.add(row(2, null, false, now));
        var unknown = ReadinessMetrics.deadlines(pending, range);
        assertThat(unknown.unverified()).isOne();
        assertThat(unknown.onTime().reason()).isEqualTo("UNVERIFIED");
        assertThat(unknown.onTime().value()).isNull();
        assertThat(unknown.onTime().numerator()).isNull();
    }
    /** 零分母与零结果不同，返工均值可大于一。 */
    @Test
    void distinguishesNoSampleAndZero() {
        assertThat(Metric.percent("k", 0, 0).reason()).isEqualTo("NO_SAMPLE");
        assertThat(Metric.percent("k", 0, 1).value()).isEqualByComparingTo("0.0");
        assertThat(Metric.mean("k", 5, 3).value()).isEqualByComparingTo("1.7");
        assertThatThrownBy(() -> Metric.percent("k", 3, 2)).isInstanceOf(IllegalArgumentException.class);
        var draft = ReadinessMetrics.calculate(null, List.of(), List.of(), "UTC", now);
        assertThat(draft.coverage().reason()).isEqualTo("NOT_CALCULATED");
        assertThat(draft.all().onTime().reason()).isEqualTo("NO_BASELINE");
    }
}
