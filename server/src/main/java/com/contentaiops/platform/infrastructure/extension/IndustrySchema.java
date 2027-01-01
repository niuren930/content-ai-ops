package com.contentaiops.platform.infrastructure.extension;

import com.contentaiops.platform.domain.asset.ContentTypeRule;
import com.contentaiops.platform.domain.asset.ContentTypeRule.*;
import com.contentaiops.platform.domain.extension.CoverageBinding;
import com.contentaiops.sdk.AssetSchemaProvider;
import java.util.*;

/** 只接入能以当前版本业务字段安全表达的定义，不把不支持的权限降级成公开字段。 */
final class IndustrySchema {
    /** 阶段名来自第一代 SDK。 */
    private static final Set<String> STAGES = Set.of("draft", "submit-review", "publish");
    /** 只负责装配映射。 */
    private IndustrySchema() {}
    /** 检查每个字段的归属、类型及允许用途并复用已有领域规范化规则。 */
    static ContentTypeRule compile(
            ModuleManifest m,
            String type,
            int version,
            String guard,
            List<AssetSchemaProvider.Field> definitions,
            Map<String, String> labels) {
        var names = new HashMap<String, String>();
        var fields = new ArrayList<Field>();
        var submit = new ArrayList<String>();
        var publish = new ArrayList<String>();
        var searchable = new ArrayList<String>();
        var exports = new ArrayList<String>();
        if (definitions.isEmpty() || definitions.size() > 20) throw invalid(type);
        for (var field : definitions) {
            var name = field.key();
            var required = field.requiredOn();
            if (labels.containsKey(name)) names.put(name, labels.get(name));
            if (!m.inputFields().contains(name)
                    || !STAGES.containsAll(required)
                    // 草稿必填也约束需求，必须允许用作匹配条件。
                    || (required.contains("draft") && !field.filterable())
                    || !"extension_data".equals(field.storage())
                    || !"asset.read".equals(field.readPermission())
                    || !"asset.write".equals(field.writePermission())
                    || field.allowModel()) throw invalid(type);
            var kind =
                    switch (field.type()) {
                        case "text" -> Kind.TEXT;
                        case "decimal" -> Kind.NUMBER;
                        case "date" -> Kind.DATE;
                        case "boolean" -> Kind.BOOLEAN;
                        case "enum" -> Kind.SINGLE;
                        default -> throw invalid(type);
                    };
            if (required.contains("submit-review")) submit.add(name);
            if (required.contains("publish")) publish.add(name);
            if (field.filterable()) searchable.add(name);
            if (field.allowExport()) exports.add(name);
            fields.add(new Field(name, kind, required.contains("draft"), field.options()));
        }
        var policy = new Industry(m.key(), 1, version, guard, submit, publish, searchable, exports, names);
        String label = labels.getOrDefault(type, m.name() + " · " + type.substring(type.indexOf('.') + 1));
        return new ContentTypeRule(
                type,
                label,
                1,
                true,
                fields,
                List.of(new Check(ContentTypeRule.INDUSTRY_CHECK, "核对行业字段及专业检查依据")),
                policy);
    }
    /** 未能可靠实现读写与用途隔离时阻止装配。 */
    private static IllegalArgumentException invalid(String type) {
        return new IllegalArgumentException("EXT_INCOMPATIBLE 行业字段类型、阶段或用途不受支持 · " + type);
    }
    /** 同一行为可被多次启停，每次均生成独立的空间类型修订。 */
    static ContentTypeRule bind(ContentTypeRule schema, CoverageBinding b, int revision) {
        var p = schema.industry();
        return new ContentTypeRule(
                schema.code(),
                schema.name(),
                revision,
                b.enabled(),
                schema.fields(),
                schema.checks(),
                new Industry(
                        b.module(),
                        b.epoch(),
                        b.behavior(),
                        p.qualityRule(),
                        p.submitRequired(),
                        p.publishRequired(),
                        p.searchable(),
                        p.exportable(),
                        p.labels()));
    }
}
