package com.contentaiops.platform.infrastructure.extension;

import com.contentaiops.platform.domain.asset.ContentTypeRule;
import com.contentaiops.platform.domain.planning.IndustrySnapshot.*;
import com.contentaiops.sdk.*;
import java.util.*;

/** 编译为宿主允许的覆盖统计，行业代码不接收业务行或数据库连接。 */
final class InsightDefinitions {
    /** 仅用于构建不可变口径。 */
    private InsightDefinitions() {}
    /** 清单允许的指标组。 */
    static final String METRICS = "metrics";
    /** 仅接受声明式报告。 */
    static final String REPORTS = "report_templates";
    /** 工具只接受宿主登记的状态筛选和需求证据输出。 */
    static final String TOOLS = "ai_tools";
    /** 清单必须同时声明使用的能力及权限。 */
    static boolean supports(ModuleManifest m) {
        var capabilities = new HashSet<>(Set.of("coverage_rules"));
        var rights = new HashSet<>(Set.of("coverage.read"));
        if (m.provides().containsKey("quality_rules")) {
            capabilities.addAll(Set.of("asset_schemas", "quality_rules"));
            rights.addAll(Set.of("asset.read", "asset.write", "review.perform"));
        }
        if (m.provides().containsKey(METRICS)) {
            if (m.provides().get(METRICS).isEmpty() || m.provides().get(METRICS).size() > 12) return false;
            capabilities.add(METRICS);
            rights.add("metric.read");
            if (m.provides().containsKey(TOOLS)) {
                if (m.provides().get(TOOLS).isEmpty() || m.provides().get(TOOLS).size() > 4) return false;
                capabilities.add(TOOLS);
                rights.add("ai.use");
            }
            if (m.provides().containsKey(REPORTS)) {
                if (m.provides().get(REPORTS).isEmpty()
                        || m.provides().get(REPORTS).size() > 8) return false;
                capabilities.add(REPORTS);
                rights.add("report.generate");
            }
        }
        return capabilities.equals(m.provides().keySet())
                && rights.equals(Set.copyOf(m.requires()))
                && rights.size() == m.requires().size();
    }
    /** 标签只能属于已声明的指标或模板。 */
    static boolean labelled(ModuleManifest m, String key) {
        return m.provides().getOrDefault(METRICS, List.of()).contains(key)
                || m.provides().getOrDefault(REPORTS, List.of()).contains(key);
    }
    /** 同一行为的指标共享获准维度，列名不参与动态查询。 */
    static Policy compile(
            ModuleManifest m,
            int behavior,
            List<IndustryModule.Provider> implementations,
            Map<String, String> labels,
            Map<String, Map<Integer, ContentTypeRule>> schemas) {
        var providers = new HashMap<String, Object>();
        for (var p : implementations) if (p.version() == behavior) providers.put(p.key(), p.implementation());
        var formulas = new ArrayList<Formula>();
        var dimensions = new TreeMap<String, String>();
        for (var key : m.provides().get(METRICS)) {
            if (!(providers.get(key) instanceof MetricProvider provider)) throw invalid(key);
            var d = provider.define(key, behavior);
            if (d == null
                    || !key.equals(d.key())
                    || behavior != d.version()
                    || !"core.coverage_line".equals(d.fact())
                    || !"as_of".equals(d.timeField())
                    || !"coverage.read".equals(d.permission())
                    || !"NULL_WITH_REASON".equals(d.zeroDenominator())
                    || d.dimensions().size() != Set.copyOf(d.dimensions()).size()
                    || d.dimensions().size() > 4
                    || !labels.containsKey(key)) throw invalid(key);
            if (!formulas.isEmpty() && !dimensions.keySet().equals(Set.copyOf(d.dimensions()))) throw invalid(key);
            for (String field : d.dimensions()) {
                for (String type : m.requirementTypes()) {
                    var schema = schemas.getOrDefault(type, Map.of()).get(behavior);
                    if (schema == null
                            || !schema.industry().searchable().contains(field)
                            || !schema.industry().exportable().contains(field)) throw invalid(key);
                }
                dimensions.put(field, labels.getOrDefault(field, field));
            }
            formulas.add(new Formula(
                    key,
                    labels.get(key),
                    Operation.valueOf(d.operation()),
                    Measure.valueOf(d.numerator()),
                    d.denominator() == null ? null : Measure.valueOf(d.denominator()),
                    d.unit()));
        }
        var templates = new ArrayList<Template>();
        for (String key : m.provides().getOrDefault(REPORTS, List.of())) {
            if (!(providers.get(key) instanceof ReportTemplateProvider provider) || !labels.containsKey(key))
                throw invalid(key);
            var t = provider.describe(key, behavior, "zh-CN");
            if (t == null || !t.parameters().equals(List.of("plan_id", "run_id", "binding_epoch"))) throw invalid(key);
            var selected = new ArrayList<String>();
            for (var section : t.sections()) {
                if (section.version() != behavior || !m.provides().get(METRICS).contains(section.metric()))
                    throw invalid(key);
                selected.add(section.metric());
            }
            templates.add(new Template(key, labels.get(key), selected, t.exports()));
        }
        var tools = new ArrayList<Tool>();
        for (var key : m.provides().getOrDefault(TOOLS, List.of())) {
            if (!(providers.get(key) instanceof AIToolProvider provider)) throw invalid(key);
            var spec = provider.describe();
            if (spec == null
                    || !key.equals(spec.key())
                    || spec.version() != behavior
                    || !"coverage.read".equals(spec.requiredAction())
                    || !"core.coverage_status.v1".equals(spec.inputSchema())
                    || !"core.revision_ids.v1".equals(spec.outputSchema())
                    || !spec.modelVisibleFields().isEmpty()) throw invalid(key);
            tools.add(new Tool(key, spec.description(), spec.timeoutMs(), spec.maxRows()));
        }
        return new Policy(dimensions, formulas, templates, tools);
    }
    /** 错误只指出有问题的能力键。 */
    private static IllegalArgumentException invalid(String key) {
        return new IllegalArgumentException("EXT_INCOMPATIBLE 行业指标或模板定义不受支持 · " + key);
    }
}
