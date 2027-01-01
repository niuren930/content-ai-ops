package com.contentaiops.platform.domain.insights;

import java.time.*;
import java.time.temporal.TemporalAdjusters;

/** 按业务时区计算自然日窗口，结束边界不含，避免把夏令时当作固定的二十四小时。 */
public enum MetricPeriod {
    /** 当地周一至下周一。 */
    THIS_WEEK,
    /** 上一个完整自然周。 */
    LAST_WEEK,
    /** 含今天的最近三十个自然日。 */
    LAST_30_DAYS,
    /** 不限日期，适用于检查历史积压。 */
    ALL;
    /** 时间归属口径。
     * @param period 用户确认的周期
     * @param timezone 业务时区
     * @param from 起点含，全部时缺省
     * @param until 终点不含，全部时缺省
     * @param observedAt 实际读取时刻，未发生的审核与交付不能提前计入
     */
    public record Window(
            MetricPeriod period,
            String timezone,
            OffsetDateTime from,
            OffsetDateTime until,
            OffsetDateTime observedAt) {
        /** 统一判断截止时刻或首次审核时刻是否落入窗口。 */
        public boolean contains(OffsetDateTime instant) {
            return from == null || (!instant.isBefore(from) && instant.isBefore(until));
        }
    }
    /** 以不可变观察时刻在业务时区划分本周、上周或近三十天。 */
    public Window at(OffsetDateTime now, String timezone) {
        ZoneId zone = ZoneId.of(timezone);
        if (this == ALL) return new Window(this, timezone, null, null, now);
        LocalDate today = now.atZoneSameInstant(zone).toLocalDate();
        LocalDate monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate start =
                switch (this) {
                    case LAST_WEEK -> monday.minusWeeks(1);
                    case LAST_30_DAYS -> today.minusDays(29);
                    default -> monday;
                };
        LocalDate end = this == LAST_30_DAYS ? today.plusDays(1) : start.plusWeeks(1);
        return new Window(
                this,
                timezone,
                start.atStartOfDay(zone).toOffsetDateTime(),
                end.atStartOfDay(zone).toOffsetDateTime(),
                now);
    }
}
