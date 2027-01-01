package com.contentaiops.sdk;

import java.util.*;

/** 声明报告结构，禁止可执行内容。 */
public interface ReportTemplateProvider {
    /** 声明报告结构，禁止可执行内容。 */
    Template describe(String key, int revision, String locale);
    /** 引用已注册指标。
     * @param metric 指标键
     * @param version 口径版本
     * @param optional 是否可省略
     */
    public record Section(String metric, int version, boolean optional) {}
    /** 声明式模板。
     * @param parameters 参数名
     * @param sections 指标段落
     * @param exports 允许导出的格式
     */
    public record Template(List<String> parameters, List<Section> sections, Set<String> exports) {
        /** 只保留不可变结构。 */
        public Template {
            parameters = List.copyOf(parameters);
            sections = List.copyOf(sections);
            exports = Set.copyOf(exports);
        }
    }
}
