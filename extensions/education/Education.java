package example.education;

import com.contentaiops.sdk.*;
import com.contentaiops.sdk.CoverageRuleProvider.*;
import java.io.*;
import java.util.*;

/** 教材适用性。审核、许可、计数和最终资格仍由平台决定。 */
public final class Education implements IndustryModule {
    /** 声明与本模块一同打包，按绝对资源名加载。 */
    @Override
    public byte[] manifest() {
        try (var input = Education.class.getResourceAsStream("/education-demo/manifest.json")) {
            return Objects.requireNonNull(input).readAllBytes();
        } catch (IOException error) {
            throw new UncheckedIOException("无法读取教材适用性清单", error);
        }
    }

    /** 业务显示名由行业工程提供，表单与历史检查仍使用原字段编码。 */
    @Override
    public Map<String,String> labels(String locale) {
        var labels = new LinkedHashMap<String,String>();
        labels.putAll(Map.of("education-demo.paper", "试卷",
                "grade", "年级", "edition", "教材版次", "answers", "附完整答案", "proofread", "答案已校对",
                "review_code", "教研审核编号", "source_note", "来源说明"));
        labels.put("education-demo.coverage", "试卷合格率");
        labels.put("education-demo.readiness", "试卷发放准备率");
        labels.put("education-demo.missing_items", "缺卷需求");
        labels.put("education-demo.missing", "缺少试卷");
        labels.put("education-demo.pending", "待上架试卷");
        labels.put("education-demo.versions", "入选版本去重");
        labels.put("education-demo.preparation", "试卷准备报告");
        return Map.copyOf(labels);
    }

    /** 指标顺序同时用于计划页和行业报告。 */
    private static final List<String> METRICS = List.of(
            "education-demo.coverage",
            "education-demo.readiness",
            "education-demo.missing_items",
            "education-demo.missing",
            "education-demo.pending",
            "education-demo.versions");

    /** 只声明所需维度与聚合，原始业务数据留在宿主。 */
    static MetricProvider.Definition metric(String key, int version) {
        var dimensions = List.of("grade", "edition");
        return switch (key) {
            case "education-demo.coverage" -> new MetricProvider.Definition(key, version, "core.coverage_line", dimensions,
                    "RATIO", "ELIGIBLE", "REQUIRED", "NULL_WITH_REASON", "as_of", "coverage.read", "份");
            case "education-demo.readiness" -> new MetricProvider.Definition(key, version, "core.coverage_line", dimensions,
                    "RATIO", "READY", "REQUIRED", "NULL_WITH_REASON", "as_of", "coverage.read", "份");
            case "education-demo.missing_items" -> new MetricProvider.Definition(key, version, "core.coverage_line", dimensions,
                    "COUNT", "MISSING_ITEMS", null, "NULL_WITH_REASON", "as_of", "coverage.read", "项");
            case "education-demo.missing" -> new MetricProvider.Definition(key, version, "core.coverage_line", dimensions,
                    "SUM", "MISSING", null, "NULL_WITH_REASON", "as_of", "coverage.read", "份");
            case "education-demo.pending" -> new MetricProvider.Definition(key, version, "core.coverage_line", dimensions,
                    "SUM", "PENDING", null, "NULL_WITH_REASON", "as_of", "coverage.read", "份");
            case "education-demo.versions" -> new MetricProvider.Definition(key, version, "core.coverage_line", dimensions,
                    "COUNT_DISTINCT", "SELECTED_VERSIONS", null, "NULL_WITH_REASON", "as_of", "coverage.read", "份");
            default -> throw new IllegalArgumentException("未登记的行业指标");
        };
    }

    /** 每次报告只选定一个批次与一个配置代次，防止混合统计。 */
    static ReportTemplateProvider.Template report(String key, int version, String locale) {
        if (!"education-demo.preparation".equals(key)) throw new IllegalArgumentException("未登记的行业报告");
        return new ReportTemplateProvider.Template(List.of("plan_id", "run_id", "binding_epoch"),
                METRICS.stream().map(metric -> new ReportTemplateProvider.Section(metric, version, false)).toList(),
                Set.of("HTML", "CSV"));
    }

    /** 仅在本次授权范围内查缺件和待上架证据，不读取客户内容。
     * @param version 需求所用的行业行为版本
     */
    record GapTool(int version) implements AIToolProvider {
        /** 已登记的只读工具，禁止向模型传送业务数据。 */
        public ToolSpec describe() {
            return new ToolSpec("education-demo.find_gaps", version, "核对试卷缺件与待上架需求",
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
            providers.add(new Provider("education-demo.curriculum_match", version, (CoverageRuleProvider) Education::evaluate));
            providers.add(new Provider("education-demo.find_gaps", version, new GapTool(version)));
            for (String metric : METRICS) providers.add(new Provider(metric, version, (MetricProvider) Education::metric));
            providers.add(new Provider("education-demo.preparation", version, (ReportTemplateProvider) Education::report));
            providers.add(new Provider("education-demo.quality", version, (QualityRuleProvider) Education::quality));
            for (String type : List.of("education-demo.paper")) {
                providers.add(new Provider(type, version, (AssetSchemaProvider) Education::schema));
            }
        }
        return List.copyOf(providers);
    }

    /** 需求匹配只填写年级和版次，专业依据在提交版本时补全。 */
    static List<AssetSchemaProvider.Field> schema(String type, int version, String locale) {
        return List.of(field("grade", "text", true, Set.of("draft")),
                field("edition", "text", true, Set.of("draft")),
                field("answers", "boolean", false, Set.of()),
                field("proofread", "boolean", false, Set.of()),
                field("review_code", "text", false, Set.of("submit-review")),
                field("source_note", "text", false, Set.of("publish")));
    }

    /** 只有匹配条件可检索和导出，内部核对编号及说明不供模型使用。 */
    private static AssetSchemaProvider.Field field(String key, String type, boolean searchable, Set<String> required) {
        return new AssetSchemaProvider.Field(key, type, List.of(), required, "extension_data",
                "asset.read", "asset.write", searchable, searchable, false);
    }

    /** 教研编号供独立审核人追溯，缺少必填值时由宿主按阶段提示。 */
    static List<QualityRuleProvider.Finding> quality(Map<String, String> fields, String template, InvocationContext context) {
        boolean valid = fields.getOrDefault("review_code", "").matches("EDU-[0-9]{4}");
        return List.of(new QualityRuleProvider.Finding("education-demo.quality", context.ruleVersion(),
                valid ? "REVIEW" : "BLOCK", context.scopeRef(), valid ? "VERIFY_CODE" : "INVALID_CODE",
                "review_code", "education-demo.review_code", valid ? "请独立核对教研记录编号与本版一致" : "请填写教研审核编号，例如 EDU-0001"));
    }

    /** 核对年级、版次和答案齐全标记，第二版还要有校对标记。 */
    static Decision evaluate(Requirement requirement, Candidate candidate, InvocationContext context) {
        for (String field : List.of("grade", "edition")) {
            var wanted = requirement.fields().get(field);
            var value = candidate.fields().get(field);
            if (wanted == null || value == null) return new Decision(Verdict.REVIEW, "MISSING_SCOPE", List.of());
            if (!wanted.equals(value)) return new Decision(Verdict.NO_MATCH, "WRONG_SCOPE", List.of(field));
        }
        var checks = switch (context.ruleVersion()) {
            case 1 -> List.of("answers");
            case 2 -> List.of("answers", "proofread");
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
