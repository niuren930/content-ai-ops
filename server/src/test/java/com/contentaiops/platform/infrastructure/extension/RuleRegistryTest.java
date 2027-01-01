package com.contentaiops.platform.infrastructure.extension;

import static org.assertj.core.api.Assertions.*;

import com.contentaiops.platform.application.extension.ExtensionFailure;
import com.contentaiops.platform.domain.extension.CoverageBinding;
import com.contentaiops.sdk.*;
import com.contentaiops.sdk.CoverageRuleProvider.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;

/** 显式装配的兼容性、故障隔离和不可信输出测试。 */
class RuleRegistryTest {
    /** 合成第一代模块，不能从业务请求注入。 */
    private static final String MANIFEST =
            """
{"manifest_version":1,"key":"education-demo","name":"教材适用性","version":"0.1.0","sdk_api":1,"platform_min":"0.1.0","platform_max_exclusive":"0.2.0","config_schema_version":1,"migration_namespace":"education_demo","schema_read_write":{},"protocols":{"http":1},"dependencies":[],"requires":["coverage.read"],"provides":{"coverage_rules":["education-demo.curriculum_match"]},"behavior_versions":{"education-demo.curriculum_match":[1,2]},"ui_slots":[],"default_enabled":false,"requirement_types":["education-demo.paper"],"input_fields":["grade","edition","answers","proofread"]}
""";
    /** 测试使用固定摘要，不依赖机器上的制品。 */
    private static final String DIGEST = "1".repeat(64);
    /** 固定的纯判断，不使用观察时刻之外的数据。 */
    private static final CoverageRuleProvider MATCH = (r, c, x) -> new Decision(Verdict.MATCH, "OK", List.of("grade"));
    /** 仅替换指定行为，模拟升级缺失。 */
    private static IndustryModule module(String manifest, CoverageRuleProvider rule) {
        return new IndustryModule() {
            /** 合成清单。 */
            public byte[] manifest() {
                return manifest.getBytes(StandardCharsets.UTF_8);
            }
            /** 固定两个版本的实际实现。 */
            public List<Provider> providers() {
                return List.of(
                        new Provider("education-demo.curriculum_match", 1, rule),
                        new Provider("education-demo.curriculum_match", 2, MATCH));
            }
        };
    }
    /** 覆盖、字段和专业检查在同一清单里声明并共同切换行为版本。 */
    private RuleRegistry governed(AssetSchemaProvider.Field field, QualityRuleProvider check) {
        var manifest = MANIFEST.replace(
                        "\"coverage.read\"", "\"coverage.read\",\"asset.read\",\"asset.write\",\"review.perform\"")
                .replace(
                        "\"coverage_rules\":",
                        "\"asset_schemas\":[\"education-demo.paper\"],\"quality_rules\":[\"education-demo.quality\"],\"coverage_rules\":")
                .replace(
                        "\"behavior_versions\":{",
                        "\"behavior_versions\":{\"education-demo.paper\":[1,2],\"education-demo.quality\":[1,2],");
        var base = module(manifest, MATCH);
        var all = new IndustryModule() {
            /** 返回含两种附加能力的声明。 */
            public byte[] manifest() {
                return base.manifest();
            }
            /** 每个版本都提供完整的三种能力。 */
            public List<Provider> providers() {
                var providers = new ArrayList<>(base.providers());
                for (int v : List.of(1, 2)) {
                    providers.add(
                            new Provider("education-demo.paper", v, (AssetSchemaProvider) (t, r, l) -> List.of(field)));
                    providers.add(new Provider("education-demo.quality", v, check));
                }
                return providers;
            }
        };
        return new RuleRegistry(Map.of(all, DIGEST));
    }
    /** 拒绝不支持的来源、授权或草稿必填但无法匹配的配置，不能静默降低权限。 */
    @Test
    void preservesFieldPolicy() {
        for (var field : List.of(
                new AssetSchemaProvider.Field(
                        "grade",
                        "text",
                        List.of(),
                        Set.of("draft"),
                        "extension_data",
                        "asset.read",
                        "asset.write",
                        false,
                        false,
                        false),
                new AssetSchemaProvider.Field(
                        "grade",
                        "text",
                        List.of(),
                        Set.of(),
                        "profile",
                        "asset.read",
                        "asset.write",
                        true,
                        false,
                        false),
                new AssetSchemaProvider.Field(
                        "grade",
                        "text",
                        List.of(),
                        Set.of(),
                        "extension_data",
                        "review.perform",
                        "asset.write",
                        true,
                        false,
                        false),
                new AssetSchemaProvider.Field(
                        "grade",
                        "text",
                        List.of(),
                        Set.of(),
                        "extension_data",
                        "asset.read",
                        "asset.write",
                        true,
                        false,
                        true))) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> governed(field, (s, t, c) -> List.of()))
                    .withMessageContaining("EXT_INCOMPATIBLE");
        }
    }
    /** 错误主体、缺失证据、过多问题与异常均不得返回成功结论。 */
    @Test
    void rejectsMalformedFindings() {
        var field = new AssetSchemaProvider.Field(
                "grade",
                "text",
                List.of(),
                Set.of("draft"),
                "extension_data",
                "asset.read",
                "asset.write",
                true,
                false,
                false);
        var ws = UUID.randomUUID();
        var id = UUID.randomUUID();
        var key = "education-demo.quality";
        var ctx = new InvocationContext(
                ws,
                "actor",
                "SUBMIT",
                id,
                3,
                "zh-CN",
                "UTC",
                Instant.now(),
                1,
                2,
                "trace",
                Instant.now().plusSeconds(10));
        var issue = new QualityRuleProvider.Finding(key, 1, "REVIEW", id, "VERIFY", "grade", "check.grade", "核对年级");
        try (var registry = governed(field, (s, t, c) -> List.of(issue))) {
            var binding = new CoverageBinding(
                    ws, "education-demo", 2, "0.1.1", DIGEST, "education-demo.curriculum_match", 1, true);
            var policy = registry.schema(binding, "education-demo.paper", 3).industry();
            assertThat(policy.exportable()).isEmpty();
            assertThat(policy.searchable()).containsExactly("grade");
            assertThat(registry.check(key, Map.of("grade", "G8"), "education-demo.paper", ctx))
                    .containsExactly(issue);
        }
        for (var bad : List.<QualityRuleProvider>of(
                (s, t, c) -> null,
                (s, t, c) -> Collections.nCopies(21, issue),
                (s, t, c) -> List.of(new QualityRuleProvider.Finding(
                        key, 1, "REVIEW", UUID.randomUUID(), "VERIFY", "grade", "check.grade", "核对年级")),
                (s, t, c) -> List.of(new QualityRuleProvider.Finding(
                        key, 1, "REVIEW", id, "VERIFY", "unknown", "check.grade", "核对年级")),
                (s, t, c) -> {
                    throw new IllegalStateException("private");
                })) {
            try (var registry = governed(field, bad)) {
                assertThatThrownBy(() -> registry.check(key, Map.of("grade", "G8"), "education-demo.paper", ctx))
                        .isInstanceOfSatisfying(ExtensionFailure.class, e -> assertThat(e.code)
                                .isEqualTo(ExtensionFailure.Code.EXT_BAD_RESULT))
                        .hasMessageNotContaining("private");
            }
        }
    }
    /** 合成工具只接收两种状态和已授权的需求修订指针。 */
    private RuleRegistry tools(boolean forgedResult, boolean invalidScope) {
        var manifest = MANIFEST.replace("\"coverage.read\"", "\"coverage.read\",\"metric.read\",\"ai.use\"")
                .replace(
                        "\"coverage_rules\":",
                        "\"metrics\":[\"education-demo.count\"],\"ai_tools\":[\"education-demo.gaps\"],\"coverage_rules\":")
                .replace(
                        "\"behavior_versions\":{",
                        "\"behavior_versions\":{\"education-demo.count\":[1,2],\"education-demo.gaps\":[1,2],");
        var base = module(manifest, MATCH);
        var combined = new IndustryModule() {
            /** 同一组已声明的行为。 */
            public byte[] manifest() {
                return base.manifest();
            }
            /** 指标标题由装配提供。 */
            public Map<String, String> labels(String locale) {
                return Map.of("education-demo.count", "需求数");
            }
            /** 以错误字段模拟企图访问未经允许的维度。 */
            public List<Provider> providers() {
                var result = new ArrayList<>(base.providers());
                for (int version : List.of(1, 2)) {
                    result.add(new Provider(
                            "education-demo.count", version, (MetricProvider) (key, v) -> new MetricProvider.Definition(
                                    key,
                                    v,
                                    "core.coverage_line",
                                    invalidScope ? List.of("review_code") : List.of(),
                                    "COUNT",
                                    "REQUIREMENTS",
                                    null,
                                    "NULL_WITH_REASON",
                                    "as_of",
                                    "coverage.read",
                                    "项")));
                    result.add(new Provider("education-demo.gaps", version, new AIToolProvider() {
                        /** 单次只允许一条证据。 */
                        public ToolSpec describe() {
                            return new ToolSpec(
                                    "education-demo.gaps",
                                    version,
                                    "查缺件",
                                    "core.coverage_status.v1",
                                    "core.revision_ids.v1",
                                    "coverage.read",
                                    1000,
                                    1,
                                    Set.of());
                        }
                        /** 返回伪造证据时宿主必须拒绝。 */
                        public ToolResult invoke(Map<String, String> input, QueryPort port, InvocationContext context) {
                            var ids = port.find(input, 1);
                            return new ToolResult(forgedResult ? List.of(UUID.randomUUID()) : ids, null);
                        }
                    }));
                }
                return result;
            }
        };
        return new RuleRegistry(Map.of(combined, DIGEST));
    }
    /** 装配、调用和输出分别复核，不能给无权标识补充内容。 */
    @Test
    void limitsToolsToApprovedEvidence() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> tools(false, true))
                .withMessageContaining("EXT_INCOMPATIBLE");
        var id = UUID.randomUUID();
        var ctx = new InvocationContext(
                UUID.randomUUID(),
                "actor",
                "INDUSTRY_TOOL",
                UUID.randomUUID(),
                3,
                "zh-CN",
                "UTC",
                Instant.now(),
                1,
                2,
                "trace",
                Instant.now().plusSeconds(5));
        try (var registry = tools(false, false);
                var forged = tools(true, false)) {
            var tool = registry.installed().getFirst().policies().get(1).tools().getFirst();
            assertThat(registry.invoke(tool, "MISSING", List.of(id), ctx)).containsExactly(id);
            assertThatThrownBy(() -> registry.invoke(tool, "MISSING", List.of(id, id), ctx))
                    .isInstanceOf(ExtensionFailure.class);
            assertThatThrownBy(() -> registry.invoke(tool, "ALL", List.of(id), ctx))
                    .isInstanceOf(ExtensionFailure.class);
            assertThatThrownBy(() -> forged.invoke(tool, "MISSING", List.of(id), ctx))
                    .isInstanceOfSatisfying(ExtensionFailure.class, e -> assertThat(e.code)
                            .isEqualTo(ExtensionFailure.Code.EXT_BAD_RESULT));
        }
    }
    /** 版本按数字段比较，上界排除。 */
    @Test
    void range() {
        assertThat(RuleRegistry.contains("0.2.0", "0.10.0", "1.0.0")).isTrue();
        assertThat(RuleRegistry.contains("0.5.0", "1.0.0", "1.0.0")).isFalse();
        assertThatIllegalArgumentException()
                .isThrownBy(() -> RuleRegistry.contains("0.1.0", "0.1.0-SNAPSHOT", "1.0.0"));
    }
    /** 不能让类路径顺序、未知字段或缺失能力改变业务规则。 */
    @Test
    void rejectsConflictingDeclarations() {
        var first = module(MANIFEST, MATCH);
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new RuleRegistry(Map.of(first, DIGEST, module(MANIFEST, MATCH), DIGEST)));
        for (String invalid : List.of(
                MANIFEST.replace("education-demo", "core"),
                MANIFEST.replace("[1,2]", "[1]"),
                MANIFEST.replace("false", "true"),
                MANIFEST.replace("sdk_api\":1", "sdk_api\":2"),
                MANIFEST.replace("0.2.0", "0.1.0"),
                MANIFEST.replace("input_fields", "unknown"),
                MANIFEST.replace(
                        "\"dependencies\":[]",
                        "\"dependencies\":[{\"key\":\"education-demo\",\"min\":\"0.1.0\",\"max_exclusive\":\"1.0.0\"}]"))) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> new RuleRegistry(Map.of(module(invalid, MATCH), DIGEST)));
        }
    }
    /** 构造授权后的最小视图并按精确版本调用。 */
    private Decision invoke(CoverageRuleProvider rule, Instant deadline) {
        try (var registry = new RuleRegistry(Map.of(module(MANIFEST, rule), DIGEST))) {
            var ws = UUID.randomUUID();
            var binding = new CoverageBinding(
                    ws, "education-demo", 4, "0.1.0", DIGEST, "education-demo.curriculum_match", 1, true);
            return registry.evaluate(
                    binding,
                    new Requirement(UUID.randomUUID(), "education-demo.paper", Map.of("grade", "G8")),
                    new Candidate(UUID.randomUUID(), Map.of()),
                    new InvocationContext(
                            ws,
                            "actor",
                            "COVERAGE_RUN",
                            UUID.randomUUID(),
                            1,
                            "zh-CN",
                            "UTC",
                            Instant.now(),
                            1,
                            4,
                            "trace",
                            deadline));
        }
    }
    /** 异常、缺失结论、错误证据和超时必须阻断整批，不透出内部消息。 */
    @Test
    void failureDoesNotBecomeNoMatch() {
        assertThat(invoke(MATCH, Instant.now().plusSeconds(2)).verdict()).isEqualTo(Verdict.MATCH);
        for (var bad : List.<CoverageRuleProvider>of(
                (r, c, x) -> null,
                (r, c, x) -> new Decision(Verdict.MATCH, "OK", List.of("secret")),
                (r, c, x) -> {
                    throw new IllegalStateException("private");
                },
                (r, c, x) -> {
                    r.fields().clear();
                    return null;
                })) {
            assertThatThrownBy(() -> invoke(bad, Instant.now().plusSeconds(2)))
                    .isInstanceOfSatisfying(ExtensionFailure.class, e -> {
                        assertThat(e.code).isEqualTo(ExtensionFailure.Code.EXT_BAD_RESULT);
                        assertThat(e.getMessage()).doesNotContain("private");
                    });
        }
        assertThatThrownBy(() -> invoke(
                        (r, c, x) -> {
                            try {
                                Thread.sleep(2000);
                            } catch (InterruptedException interrupted) {
                                Thread.currentThread().interrupt();
                            }
                            return MATCH.evaluate(r, c, x);
                        },
                        Instant.now().plusMillis(100)))
                .isInstanceOfSatisfying(
                        ExtensionFailure.class, e -> assertThat(e.code).isEqualTo(ExtensionFailure.Code.EXT_TIMEOUT));
    }
}
