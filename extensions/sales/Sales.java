package example.sales;

import com.contentaiops.sdk.*;
import com.contentaiops.sdk.CoverageRuleProvider.*;
import java.io.*;
import java.util.*;

/** 销售资料适用性。审核、许可、计数和最终资格仍由平台决定。 */
public final class Sales implements IndustryModule {
    /** 声明与本模块一同打包，按绝对资源名加载。 */
    @Override
    public byte[] manifest() {
        try (var input = Sales.class.getResourceAsStream("/sales-demo/manifest.json")) {
            return Objects.requireNonNull(input).readAllBytes();
        } catch (IOException error) {
            throw new UncheckedIOException("无法读取销售资料适用性清单", error);
        }
    }

    /** 业务显示名由行业工程提供，表单与历史检查仍使用原字段编码。 */
    @Override
    public Map<String,String> labels(String locale) {
        var labels = new LinkedHashMap<String,String>();
        labels.putAll(Map.of("sales-demo.brochure", "产品手册", "sales-demo.case", "客户案例",
                "region", "适用地区", "product", "产品线", "approved", "已确认可对客使用", "verified", "已完成二次核验",
                "review_code", "销售审核编号", "source_note", "来源说明"));
        labels.put("sales-demo.coverage", "对客资料合格率");
        labels.put("sales-demo.readiness", "对客渠道准备率");
        labels.put("sales-demo.missing_items", "缺件需求");
        labels.put("sales-demo.missing", "缺少资料");
        labels.put("sales-demo.pending", "待上架资料");
        labels.put("sales-demo.versions", "入选版本去重");
        labels.put("sales-demo.preparation", "销售资料备齐报告");
        return Map.copyOf(labels);
    }

    /** 指标顺序同时用于计划页和行业报告。 */
    private static final List<String> METRICS = List.of(
            "sales-demo.coverage",
            "sales-demo.readiness",
            "sales-demo.missing_items",
            "sales-demo.missing",
            "sales-demo.pending",
            "sales-demo.versions");

    /** 只声明所需维度与聚合，原始业务数据留在宿主。 */
    static MetricProvider.Definition metric(String key, int version) {
        var dimensions = List.of("product", "region");
        return switch (key) {
            case "sales-demo.coverage" -> new MetricProvider.Definition(key, version, "core.coverage_line", dimensions,
                    "RATIO", "ELIGIBLE", "REQUIRED", "NULL_WITH_REASON", "as_of", "coverage.read", "份");
            case "sales-demo.readiness" -> new MetricProvider.Definition(key, version, "core.coverage_line", dimensions,
                    "RATIO", "READY", "REQUIRED", "NULL_WITH_REASON", "as_of", "coverage.read", "份");
            case "sales-demo.missing_items" -> new MetricProvider.Definition(key, version, "core.coverage_line", dimensions,
                    "COUNT", "MISSING_ITEMS", null, "NULL_WITH_REASON", "as_of", "coverage.read", "项");
            case "sales-demo.missing" -> new MetricProvider.Definition(key, version, "core.coverage_line", dimensions,
                    "SUM", "MISSING", null, "NULL_WITH_REASON", "as_of", "coverage.read", "份");
            case "sales-demo.pending" -> new MetricProvider.Definition(key, version, "core.coverage_line", dimensions,
                    "SUM", "PENDING", null, "NULL_WITH_REASON", "as_of", "coverage.read", "份");
            case "sales-demo.versions" -> new MetricProvider.Definition(key, version, "core.coverage_line", dimensions,
                    "COUNT_DISTINCT", "SELECTED_VERSIONS", null, "NULL_WITH_REASON", "as_of", "coverage.read", "份");
            default -> throw new IllegalArgumentException("未登记的行业指标");
        };
    }

    /** 每次报告只选定一个批次与一个配置代次，防止混合统计。 */
    static ReportTemplateProvider.Template report(String key, int version, String locale) {
        if (!"sales-demo.preparation".equals(key)) throw new IllegalArgumentException("未登记的行业报告");
        return new ReportTemplateProvider.Template(List.of("plan_id", "run_id", "binding_epoch"),
                METRICS.stream().map(metric -> new ReportTemplateProvider.Section(metric, version, false)).toList(),
                Set.of("HTML", "CSV", "MARKDOWN"));
    }

    /** 仅在本次授权范围内查缺件和待上架证据，不读取客户内容。
     * @param version 需求所用的行业行为版本
     */
    record GapTool(int version) implements AIToolProvider {
        /** 已登记的只读工具，禁止向模型传送业务数据。 */
        public ToolSpec describe() {
            return new ToolSpec("sales-demo.find_gaps", version, "核对对客资料缺件与待上架需求",
                    "core.coverage_status.v1", "core.revision_ids.v1", "coverage.read", 1000, 10, Set.of());
        }
        /** 只返回宿主本次查询给出的需求修订指针。 */
        public ToolResult invoke(Map<String,String> input, QueryPort port, InvocationContext context) {
            if (version != context.ruleVersion() || !Set.of("MISSING", "PENDING").contains(input.get("status")))
                throw new IllegalArgumentException("无法识别查询条件");
            var ids = port.find(input, describe().maxRows());
            return new ToolResult(ids, ids.isEmpty() ? "NO_MATCH" : null);
        }
    }

    /** 两个行为同时注册，原需求可继续使用第一版。 */
    @Override
    public List<Provider> providers() {
        var providers = new ArrayList<Provider>();
        for (int version : List.of(1, 2)) {
            providers.add(new Provider("sales-demo.market_match", version, (CoverageRuleProvider) Sales::evaluate));
            providers.add(new Provider("sales-demo.find_gaps", version, new GapTool(version)));
            for (String metric : METRICS) providers.add(new Provider(metric, version, (MetricProvider) Sales::metric));
            providers.add(new Provider("sales-demo.preparation", version, (ReportTemplateProvider) Sales::report));
            providers.add(new Provider("sales-demo.quality", version, (QualityRuleProvider) Sales::quality));
            for (String type : List.of("sales-demo.brochure", "sales-demo.case")) {
                providers.add(new Provider(type, version, (AssetSchemaProvider) Sales::schema));
            }
        }
        return List.copyOf(providers);
    }

    /** 需求匹配只填写产品和地区，专业依据在提交版本时补全。 */
    static List<AssetSchemaProvider.Field> schema(String type, int version, String locale) {
        return List.of(field("product", "text", true, Set.of("draft")),
                field("region", "text", true, Set.of("draft")),
                field("approved", "boolean", false, Set.of()),
                field("verified", "boolean", false, Set.of()),
                field("review_code", "text", false, Set.of("submit-review")),
                field("source_note", "text", false, Set.of("publish")));
    }

    /** 只有匹配条件可检索和导出，内部核对编号及说明不供模型使用。 */
    private static AssetSchemaProvider.Field field(String key, String type, boolean searchable, Set<String> required) {
        return new AssetSchemaProvider.Field(key, type, List.of(), required, "extension_data",
                "asset.read", "asset.write", searchable, searchable, false);
    }

    /** 销售编号供独立审核人追溯，缺少必填值时由宿主按阶段提示。 */
    static List<QualityRuleProvider.Finding> quality(Map<String, String> fields, String template, InvocationContext context) {
        boolean valid = fields.getOrDefault("review_code", "").matches("SALE-[0-9]{4}");
        return List.of(new QualityRuleProvider.Finding("sales-demo.quality", context.ruleVersion(),
                valid ? "REVIEW" : "BLOCK", context.scopeRef(), valid ? "VERIFY_CODE" : "INVALID_CODE",
                "review_code", "sales-demo.review_code", valid ? "请独立核对对客审核记录编号与本版一致" : "请填写销售审核编号，例如 SALE-0001"));
    }

    /** 核对产品线、地区和对客确认标记，第二版还要有区域复核标记。 */
    static Decision evaluate(Requirement requirement, Candidate candidate, InvocationContext context) {
        for (String field : List.of("product", "region")) {
            var wanted = requirement.fields().get(field);
            var value = candidate.fields().get(field);
            if (wanted == null || value == null) return new Decision(Verdict.REVIEW, "MISSING_SCOPE", List.of());
            if (!wanted.equals(value)) return new Decision(Verdict.NO_MATCH, "WRONG_SCOPE", List.of(field));
        }
        var checks = switch (context.ruleVersion()) {
            case 1 -> List.of("approved");
            case 2 -> List.of("approved", "verified");
            default -> throw new IllegalArgumentException("不支持的规则版本");
        };
        for (var flag : checks) {
            var value = candidate.fields().get(flag);
            if (value == null) return new Decision(Verdict.REVIEW, "MISSING_EVIDENCE", List.of());
            if (!value.equals("true")) return new Decision(Verdict.NO_MATCH, "NOT_CONFIRMED", List.of(flag));
        }
        return new Decision(Verdict.MATCH, "CONFIRMED", checks);
    }
}
