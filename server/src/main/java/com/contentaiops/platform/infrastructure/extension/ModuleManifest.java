package com.contentaiops.platform.infrastructure.extension;

import java.util.*;

/** 按 SDK 第一代清单严格反序列化，缺失必需字段立即拒绝。
 * @param manifestVersion 清单格式
 * @param key 模块键
 * @param name 显示名称
 * @param version 精确代码版本
 * @param sdkApi 接口世代
 * @param platformMin 平台版本下界含
 * @param platformMaxExclusive 平台版本上界不含
 * @param configSchemaVersion 配置版本
 * @param migrationNamespace 预留私表空间
 * @param schemaReadWrite 数据读写范围
 * @param protocols 消费协议世代
 * @param dependencies 硬依赖
 * @param requires 操作集合
 * @param provides 能力键
 * @param behaviorVersions 行为版本
 * @param uiSlots 页面插槽
 * @param defaultEnabled 是否默认启用，必须为否
 * @param requirementTypes 需求类型
 * @param inputFields 允许交给规则的业务字段
 */
public record ModuleManifest(
        int manifestVersion,
        String key,
        String name,
        String version,
        int sdkApi,
        String platformMin,
        String platformMaxExclusive,
        int configSchemaVersion,
        String migrationNamespace,
        Map<String, List<Integer>> schemaReadWrite,
        Map<String, Integer> protocols,
        List<Dependency> dependencies,
        List<String> requires,
        Map<String, List<String>> provides,
        Map<String, List<Integer>> behaviorVersions,
        List<String> uiSlots,
        boolean defaultEnabled,
        List<String> requirementTypes,
        List<String> inputFields) {
    /** 依赖范围。
     * @param key 依赖模块
     * @param min 含下界
     * @param maxExclusive 不含上界
     */
    public record Dependency(String key, String min, String maxExclusive) {}
}
