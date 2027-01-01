package com.contentaiops.sdk;

import java.util.*;

/** 定义通用表单的字段约束。 */
public interface AssetSchemaProvider {
    /** 定义通用表单的字段约束。 */
    List<Field> describe(String typeKey, int revision, String locale);
    /** 稳定字段与用途授权。
     * @param key 字段编码
     * @param type 字段类型
     * @param options 枚举值
     * @param requiredOn 必填阶段
     * @param storage 权威来源
     * @param readPermission 读权限
     * @param writePermission 写权限
     * @param filterable 允许检索
     * @param allowExport 允许导出
     * @param allowModel 允许给模型
     */
    public record Field(
            String key,
            String type,
            List<String> options,
            Set<String> requiredOn,
            String storage,
            String readPermission,
            String writePermission,
            boolean filterable,
            boolean allowExport,
            boolean allowModel) {
        /** 列表和集合均不可变。 */
        public Field {
            options = List.copyOf(options);
            requiredOn = Set.copyOf(requiredOn);
        }
    }
}
