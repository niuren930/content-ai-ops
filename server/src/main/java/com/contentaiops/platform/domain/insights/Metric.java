package com.contentaiops.platform.domain.insights;

import java.math.*;

/** 统一保留原始分子、分母及一位小数展示值。无值原因与实际为零的结果分开。
 * @param key 稳定指标键
 * @param version 口径版本
 * @param unit PERCENT 表示百分比，MEAN 表示次每单，COUNT 表示数量
 * @param numerator 对应业务数量，无依据时缺省
 * @param denominator 对应样本总量，计数或未知时缺省
 * @param value 汇总后四舍五入的展示值，无值时缺省
 * @param reason 无值的原因码，有值时缺省
 */
public record Metric(
        String key, int version, String unit, Long numerator, Long denominator, BigDecimal value, String reason) {
    /** 首版口径与覆盖算法版本分别记录。 */
    private static final int VERSION = 1;
    /** 仅对同范围分子、分母计算百分比。 */
    public static Metric percent(String key, long numerator, long denominator) {
        if (numerator > denominator) throw new IllegalArgumentException("分子不能大于样本数");
        return divide(key, "PERCENT", numerator, denominator, 100);
    }
    /** 返工次数包含重复退回，允许均值大于一。 */
    public static Metric mean(String key, long times, long count) {
        return divide(key, "MEAN", times, count, 1);
    }
    /** 计数不虚构分母。 */
    public static Metric count(String key, long count) {
        return new Metric(key, VERSION, "COUNT", count, null, BigDecimal.valueOf(count), null);
    }
    /** 无法核对时不能以零补齐。 */
    public static Metric unavailable(String key, String unit, String reason) {
        return new Metric(key, VERSION, unit, null, null, null, reason);
    }
    /** 只有完整的样本数才能计算。 */
    private static Metric divide(String key, String unit, long n, long d, long scale) {
        if (n < 0 || d < 0) throw new IllegalArgumentException("统计数量不能为负");
        if (d == 0) return new Metric(key, VERSION, unit, n, d, null, "NO_SAMPLE");
        return new Metric(
                key,
                VERSION,
                unit,
                n,
                d,
                BigDecimal.valueOf(n)
                        .multiply(BigDecimal.valueOf(scale))
                        .divide(BigDecimal.valueOf(d), 1, RoundingMode.HALF_UP),
                null);
    }
}
