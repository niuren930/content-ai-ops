package com.contentaiops.platform.infrastructure.extension;

import static com.contentaiops.platform.application.extension.ExtensionFailure.Code.*;
import static com.contentaiops.platform.infrastructure.extension.InsightDefinitions.*;

import com.contentaiops.platform.application.extension.ExtensionFailure;
import com.contentaiops.platform.application.port.out.extension.IndustryRules;
import com.contentaiops.platform.domain.asset.ContentTypeRule;
import com.contentaiops.platform.domain.extension.CoverageBinding;
import com.contentaiops.platform.domain.planning.IndustrySnapshot;
import com.contentaiops.sdk.*;
import com.contentaiops.sdk.CoverageRuleProvider.*;
import com.contentaiops.sdk.QualityRuleProvider.Finding;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/** 仅由编译期装配入口提供显式实例，拒绝不完整的清单、重复声明和越界依赖。 */
public final class RuleRegistry implements IndustryRules, AutoCloseable {
    /** 当前宿主扩展契约版本，与社区应用包的开发标记分开。 */
    public static final String PLATFORM = "0.1.2";
    /** 能力按键与行为共同寻址。 */
    private final Map<String, Map<Integer, CoverageRuleProvider>> rules = new HashMap<>();
    /** 装配时一次性读取并校验字段规则，运行中不能替换。 */
    private final Map<String, Map<Integer, ContentTypeRule>> schemas = new HashMap<>();
    /** 每个质量检查键按明确的行为版本寻址。 */
    private final Map<String, Map<Integer, QualityRuleProvider>> quality = new HashMap<>();
    /** 工具由明确键与行为寻址，不能在运行时传入实现。 */
    private final Map<String, Map<Integer, AIToolProvider>> tools = new HashMap<>();
    /** 按依赖顺序固定的已安装清单。 */
    private final List<Module> modules;
    /** 执行资源有硬上限，失控规则不能耗尽宿主线程。 */
    private final ExecutorService pool = new ThreadPoolExecutor(
            4,
            4,
            30,
            TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(16),
            Thread.ofPlatform().daemon().name("industry-rule-", 0).factory());
    /** 先完成整组校验再启动容器，不接受动态安装。 */
    public RuleRegistry(Map<IndustryModule, String> assembly) {
        try {
            modules = register(assembly);
        } catch (RuntimeException | Error error) {
            close();
            throw error;
        }
    }
    /** 清单或字段初始化失败也要释放已启动的执行线程。 */
    private List<Module> register(Map<IndustryModule, String> assembly) {
        var mapper = com.fasterxml.jackson.databind.json.JsonMapper.builder()
                .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                .enable(
                        DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                        DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,
                        DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES,
                        DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .disable(
                        DeserializationFeature.ACCEPT_FLOAT_AS_INT,
                        DeserializationFeature.ACCEPT_EMPTY_STRING_AS_NULL_OBJECT)
                .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
                .build();
        var manifests = new TreeMap<String, ModuleManifest>();
        var namespaces = new HashSet<String>();
        var types = new HashSet<String>();
        var registry = new TreeMap<String, Module>();
        for (var entry : assembly.entrySet()) {
            var module = entry.getKey();
            ModuleManifest m;
            try {
                m = mapper.readValue(module.manifest(), ModuleManifest.class);
            } catch (java.io.IOException | RuntimeException e) {
                throw new IllegalArgumentException("EXT_INCOMPATIBLE 行业清单格式无效");
            }
            validate(m);
            if (manifests.putIfAbsent(m.key(), m) != null
                    || !namespaces.add(m.migrationNamespace())
                    || m.requirementTypes().stream().anyMatch(t -> !types.add(t))) throw conflict(m.key());
            String rule = m.provides().get("coverage_rules").getFirst();
            var providers = new TreeMap<Integer, CoverageRuleProvider>();
            var implementations = List.copyOf(module.providers());
            var labels = run(Instant.now().plusSeconds(3), () -> Map.copyOf(module.labels("zh-CN")));
            for (var label : labels.entrySet()) {
                if ((!m.inputFields().contains(label.getKey())
                                && !m.requirementTypes().contains(label.getKey())
                                && !labelled(m, label.getKey()))
                        || label.getValue().isBlank()
                        || label.getValue().length() > 64
                        || label.getValue().chars().anyMatch(Character::isISOControl)) throw conflict(m.key());
            }
            String guard = registerChecks(m, implementations, labels);
            for (var provider : implementations) {
                if (!rule.equals(provider.key())) continue;
                if (!(provider.implementation() instanceof CoverageRuleProvider impl)
                        || providers.putIfAbsent(provider.version(), impl) != null) throw conflict(m.key());
                try {
                    if (java.lang.reflect.Modifier.isAbstract(impl.getClass()
                            .getMethod("evaluate", Requirement.class, Candidate.class, InvocationContext.class)
                            .getModifiers())) throw conflict(rule);
                } catch (NoSuchMethodException ex) {
                    throw conflict(rule);
                }
            }
            if (!providers.keySet().equals(Set.copyOf(m.behaviorVersions().get(rule)))
                    || !entry.getValue().matches("[0-9a-f]{64}")) throw conflict(m.key());
            rules.put(rule, Map.copyOf(providers));
            var policies = new TreeMap<Integer, IndustrySnapshot.Policy>();
            if (m.provides().containsKey(METRICS)) {
                for (int v : providers.keySet()) {
                    try {
                        policies.put(
                                v,
                                run(
                                        Instant.now().plusSeconds(3),
                                        () -> InsightDefinitions.compile(m, v, implementations, labels, schemas)));
                    } catch (ExtensionFailure failure) {
                        throw new IllegalArgumentException("EXT_INCOMPATIBLE 行业指标或报告声明无效 · " + m.key() + " v" + v);
                    }
                }
            }
            for (var p : implementations)
                if (m.provides().getOrDefault(TOOLS, List.of()).contains(p.key()))
                    tools.computeIfAbsent(p.key(), ignored -> new HashMap<>())
                            .put(p.version(), (AIToolProvider) p.implementation());
            registry.put(
                    m.key(),
                    new Module(
                            m.key(),
                            m.name(),
                            m.version(),
                            entry.getValue(),
                            rule,
                            List.copyOf(providers.keySet()),
                            m.requirementTypes(),
                            m.inputFields(),
                            m.dependencies().stream()
                                    .map(ModuleManifest.Dependency::key)
                                    .toList(),
                            guard,
                            policies));
        }
        var ordered = new LinkedHashSet<String>();
        for (var m : manifests.values()) visit(m, manifests, new HashSet<>(), ordered);
        return ordered.stream().map(registry::get).toList();
    }
    /** 精确正式版本按三个数字比较，不接受前导零、后缀和浮动范围。 */
    private static List<Integer> version(String v) {
        if (v == null || !v.matches("(0|[1-9][0-9]{0,8})([.](0|[1-9][0-9]{0,8})){2}"))
            throw new IllegalArgumentException("EXT_INCOMPATIBLE 版本必须为三段数字");
        return Arrays.stream(v.split("[.]")).map(Integer::valueOf).toList();
    }
    /** 版本区间左闭右开。 */
    static boolean contains(String lower, String current, String upper) {
        var a = version(lower);
        var b = version(current);
        var c = version(upper);
        return Arrays.compare(a.toArray(Integer[]::new), b.toArray(Integer[]::new)) <= 0
                && Arrays.compare(b.toArray(Integer[]::new), c.toArray(Integer[]::new)) < 0;
    }
    /** 只接受已接入业务流程的能力和允许传给规则的字段。 */
    private static void validate(ModuleManifest m) {
        version(m.version());
        if (!m.key().matches("[a-z][a-z0-9-]{0,39}")
                || m.key().equals("core")
                || m.name().isBlank()
                || m.name().length() > 64
                || m.manifestVersion() != 1
                || m.sdkApi() != 1
                || m.configSchemaVersion() != 1
                || m.defaultEnabled()
                || !contains(m.platformMin(), PLATFORM, m.platformMaxExclusive())
                || !m.protocols().equals(Map.of("http", 1))
                || !m.uiSlots().isEmpty()
                || !m.schemaReadWrite().isEmpty()
                || !InsightDefinitions.supports(m)
                || !m.migrationNamespace().matches("[a-z][a-z0-9_]{0,62}")
                || Set.of("public", "core", "information_schema").contains(m.migrationNamespace())
                || m.migrationNamespace().startsWith("pg_")
                || m.provides().get("coverage_rules").size() != 1)
            throw new IllegalArgumentException("EXT_INCOMPATIBLE 不支持的模块范围、协议或能力");
        var rule = m.provides().get("coverage_rules").getFirst();
        var versions = m.behaviorVersions().get(rule);
        if (!qualified(m, rule)
                || versions == null
                || versions.isEmpty()
                || versions.stream().anyMatch(v -> v < 1)
                || Set.copyOf(versions).size() != versions.size()
                || m.requirementTypes().isEmpty()
                || m.requirementTypes().size() > 20
                || m.requirementTypes().stream().anyMatch(t -> !qualified(m, t))
                || m.inputFields().isEmpty()
                || m.inputFields().size() > 20
                || m.inputFields().stream().anyMatch(f -> !f.matches("[a-z][a-z0-9_]{0,63}"))
                || Set.copyOf(m.inputFields()).size() != m.inputFields().size()) throw conflict(m.key());
    }
    /** 同一模块下的字段、质量和覆盖共同切换，旧的纯覆盖模块仍可独立装载。 */
    private String registerChecks(
            ModuleManifest m, List<IndustryModule.Provider> implementations, Map<String, String> labels) {
        var keys = new HashSet<String>();
        var coverage = m.provides().get("coverage_rules").getFirst();
        for (var group : m.provides().values())
            for (var key : group) if (!qualified(m, key) || !keys.add(key)) throw conflict(m.key());
        if (!keys.equals(m.behaviorVersions().keySet())) throw conflict(m.key());
        var expected = new HashSet<String>();
        for (String key : keys) {
            if (!m.behaviorVersions().get(key).equals(m.behaviorVersions().get(coverage))) throw conflict(key);
            for (int version : m.behaviorVersions().get(key)) expected.add(key + "/" + version);
        }
        for (var p : implementations) if (!expected.remove(p.key() + "/" + p.version())) throw conflict(m.key());
        if (!expected.isEmpty()) throw conflict(m.key());
        if (!m.provides().containsKey("quality_rules")) return null;
        var checks = m.provides().get("quality_rules");
        var types = m.provides().get("asset_schemas");
        if (checks.size() != 1 || !Set.copyOf(types).equals(Set.copyOf(m.requirementTypes()))) throw conflict(m.key());
        var guard = checks.getFirst();
        for (var p : implementations) {
            if (p.key().equals(coverage)
                    || labelled(m, p.key())
                    || m.provides().getOrDefault(TOOLS, List.of()).contains(p.key())) continue;
            if (p.key().equals(guard) && p.implementation() instanceof QualityRuleProvider check) {
                if (java.lang.reflect.Modifier.isAbstract(
                        method(check, "check", Map.class, String.class, InvocationContext.class)
                                .getModifiers())) throw conflict(guard);
                quality.computeIfAbsent(guard, ignored -> new HashMap<>()).put(p.version(), check);
            } else if (types.contains(p.key()) && p.implementation() instanceof AssetSchemaProvider schema) {
                var fields = run(
                        Instant.now().plusSeconds(3),
                        () -> List.copyOf(schema.describe(p.key(), p.version(), "zh-CN")));
                schemas.computeIfAbsent(p.key(), ignored -> new HashMap<>())
                        .put(p.version(), IndustrySchema.compile(m, p.key(), p.version(), guard, fields, labels));
            } else throw conflict(m.key());
        }
        return guard;
    }
    /** 启动时发现接口缺失，避免首个业务调用才发生二进制错误。 */
    private static java.lang.reflect.Method method(Object instance, String name, Class<?>... types) {
        try {
            return instance.getClass().getMethod(name, types);
        } catch (NoSuchMethodException e) {
            throw conflict(name);
        }
    }
    /** 不能覆盖核心或其他行业的类型与能力。 */
    private static boolean qualified(ModuleManifest m, String key) {
        return key.length() <= 64 && key.matches(m.key() + "[.][a-z][a-z0-9_]*");
    }
    /** 硬依赖必须齐全、版本匹配且无环。 */
    private static void visit(
            ModuleManifest m, Map<String, ModuleManifest> all, Set<String> stack, Set<String> ordered) {
        if (ordered.contains(m.key())) return;
        if (!stack.add(m.key())) throw conflict(m.key());
        var seen = new HashSet<String>();
        for (var d : m.dependencies()) {
            var next = all.get(d.key());
            if (next == null || !seen.add(d.key()) || !contains(d.min(), next.version(), d.maxExclusive()))
                throw conflict(m.key());
            visit(next, all, stack, ordered);
        }
        stack.remove(m.key());
        ordered.add(m.key());
    }
    /** 对外不携带未经校验的输入。 */
    private static IllegalArgumentException conflict(String key) {
        return new IllegalArgumentException("EXT_CONFLICT 能力或依赖冲突 · " + key);
    }
    /** 已校验模块快照。 */
    @Override
    public List<Module> installed() {
        return modules;
    }
    /** 整批共享截止时间，非法输出、异常和超时不能产生计数。 */
    @Override
    public Decision evaluate(
            CoverageBinding binding, Requirement requirement, Candidate candidate, InvocationContext context) {
        var provider = rules.getOrDefault(binding.rule(), Map.of()).get(binding.behavior());
        if (provider == null
                || !binding.enabled()
                || !binding.workspaceId().equals(context.workspaceId())
                || binding.behavior() != context.ruleVersion()
                || binding.epoch() != context.configRevision())
            throw new ExtensionFailure(EXT_INCOMPATIBLE, "原行业规则不可用，无法核验");
        return run(context.deadline(), () -> {
            var result = provider.evaluate(requirement, candidate, context);
            if (result == null
                    || result.verdict() == null
                    || result.reason() == null
                    || !result.reason().matches("[A-Z][A-Z0-9_]{0,63}")
                    || result.evidence().size() > 20
                    || result.evidence().stream()
                            .anyMatch(k -> !candidate.fields().containsKey(k)
                                    && !requirement.fields().containsKey(k))) throw new IllegalStateException();
            return result;
        });
    }
    /** 在锁内绑定已经校验的行业定义，停用生成独立禁用修订。 */
    @Override
    public ContentTypeRule schema(CoverageBinding binding, String type, int revision) {
        var source = schemas.getOrDefault(type, Map.of()).get(binding.behavior());
        if (source == null || !binding.module().equals(source.industry().module()))
            throw new ExtensionFailure(EXT_INCOMPATIBLE, "缺少匹配的行业字段版本");
        return IndustrySchema.bind(source, binding, revision);
    }
    /** 结果在受限执行线程内复制，异常与超时不得解释成检查通过。 */
    @Override
    public List<Finding> check(String rule, Map<String, String> fields, String template, InvocationContext context) {
        var provider = quality.getOrDefault(rule, Map.of()).get(context.ruleVersion());
        if (provider == null) throw new ExtensionFailure(EXT_INCOMPATIBLE, "缺少原有的专业检查规则");
        return run(context.deadline(), () -> {
            var results = List.copyOf(provider.check(Map.copyOf(fields), template, context));
            if (results.size() > 20) throw new IllegalArgumentException();
            for (var f : results)
                if (!rule.equals(f.key())
                        || f.templateRevision() != context.ruleVersion()
                        || !context.scopeRef().equals(f.subjectId())
                        || !Set.of("BLOCK", "REVIEW", "INFO").contains(f.severity())
                        || !f.result().matches("[A-Z][A-Z0-9_]{0,63}")
                        || !f.messageKey().matches("[a-zA-Z0-9._-]{1,100}")
                        || !fields.containsKey(f.evidence())
                        || f.suggestedFix().isBlank()
                        || f.suggestedFix().length() > 180
                        || f.suggestedFix().chars().anyMatch(Character::isISOControl))
                    throw new IllegalArgumentException();
            return results;
        });
    }
    /** 插件仅获一次只读查询机会，输入、证据与结果均受宿主限制。 */
    @Override
    public List<UUID> invoke(IndustrySnapshot.Tool tool, String status, List<UUID> allowed, InvocationContext context) {
        var provider = tools.getOrDefault(tool.key(), Map.of()).get(context.ruleVersion());
        if (provider == null) throw new ExtensionFailure(EXT_INCOMPATIBLE, "原行业查询工具不可用");
        var input = Map.of("status", status);
        var evidence = List.copyOf(allowed);
        if (evidence.size() > tool.maxRows() || !Set.of("MISSING", "PENDING").contains(status))
            throw new ExtensionFailure(EXT_BAD_RESULT, "行业查询范围无效");
        return run(context.deadline(), () -> {
            var used = new java.util.concurrent.atomic.AtomicInteger();
            var result = provider.invoke(
                    input,
                    (filters, limit) -> {
                        if (used.incrementAndGet() != 1 || !input.equals(filters) || limit != tool.maxRows()) {
                            used.set(-1);
                            throw new IllegalArgumentException();
                        }
                        return evidence;
                    },
                    context);
            if (used.get() != 1
                    || result == null
                    || !result.evidenceIds().equals(evidence)
                    || !Objects.equals(result.reason(), evidence.isEmpty() ? "NO_MATCH" : null))
                throw new IllegalArgumentException();
            return result.evidenceIds();
        });
    }
    /** 共用有界线程池和截止时间，返回宿主定义的错误。 */
    private <T> T run(Instant deadline, Callable<T> operation) {
        Future<T> pending = null;
        try {
            if (!deadline.isAfter(Instant.now())) throw new TimeoutException();
            pending = pool.submit(operation);
            var result = pending.get(Duration.between(Instant.now(), deadline).toNanos(), TimeUnit.NANOSECONDS);
            if (!deadline.isAfter(Instant.now())) throw new TimeoutException();
            return result;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ExtensionFailure(EXT_TIMEOUT, "行业检查已中止，请稍后重试");
        } catch (TimeoutException | RejectedExecutionException e) {
            throw new ExtensionFailure(EXT_TIMEOUT, "行业检查超时或繁忙，请稍后重试");
        } catch (ExecutionException | RuntimeException e) {
            throw new ExtensionFailure(EXT_BAD_RESULT, "行业检查失败，请联系管理员核对规则");
        } finally {
            if (pending != null && !pending.isDone()) pending.cancel(true);
        }
    }
    /** 宿主退出时释放本实例的执行资源。 */
    @Override
    public void close() {
        pool.shutdownNow();
    }
}
