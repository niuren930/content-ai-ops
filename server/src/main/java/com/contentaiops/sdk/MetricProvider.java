package com.contentaiops.sdk;

import java.util.*;

/** 声明受控事实集和聚合，不接收查询语句。 */
public interface MetricProvider {
    /** 声明受控事实集和聚合，不接收查询语句。 */
    Definition define(String key, int version);
    /** 统计口径。
     * @param key 指标键
     * @param version 口径
     * @param fact 事实集
     * @param dimensions 允许维度
     * @param operation 聚合函数
     * @param numerator 分子字段
     * @param denominator 分母字段
     * @param zeroDenominator 无值策略
     * @param timeField 时间字段
     * @param permission 读取动作
     * @param unit 统计单位
     */
    public record Definition(
            String key,
            int version,
            String fact,
            List<String> dimensions,
            String operation,
            String numerator,
            String denominator,
            String zeroDenominator,
            String timeField,
            String permission,
            String unit) {
        /** 复制分组白名单。 */
        public Definition {
            dimensions = List.copyOf(dimensions);
        }
    }
}
