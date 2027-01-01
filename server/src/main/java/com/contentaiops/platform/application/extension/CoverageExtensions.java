package com.contentaiops.platform.application.extension;

import static com.contentaiops.platform.application.extension.ExtensionFailure.Code.*;

import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.port.out.extension.ExtensionRepository;
import com.contentaiops.platform.application.port.out.extension.ExtensionRepository.*;
import com.contentaiops.platform.application.port.out.extension.IndustryRules;
import com.contentaiops.platform.application.port.out.extension.IndustryRules.Module;
import com.contentaiops.platform.domain.extension.CoverageBinding;
import com.contentaiops.platform.domain.planning.*;
import com.contentaiops.sdk.CoverageRuleProvider.*;
import com.contentaiops.sdk.InvocationContext;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** 在宿主资格判定之后执行已绑定的附加规则。 */
@Service
public class CoverageExtensions {
    /** 编译期装配。 */
    private final IndustryRules rules;
    /** 空间级配置和冻结指针。 */
    private final ExtensionRepository store;
    /** 注入在宿主资格判定之后执行已绑定的附加规则所需依赖。 */
    public CoverageExtensions(IndustryRules rules, ExtensionRepository store) {
        this.rules = rules;
        this.store = store;
    }
    /** 单批共享预算，包含全部行业候选，单位秒。 */
    private static final int BUDGET_SECONDS = 3;
    /** 不允许停用或缺席时退回通用判断。 */
    private ExtensionFailure unavailable(String key) {
        return new ExtensionFailure(EXT_DISABLED, "行业能力 " + key + " 未启用或缺少原规则，请联系空间管理员");
    }
    /** 当前空间能实际执行的默认规则，前置模块不可缺失。 */
    private Map<String, Module> active(UUID ws, List<Current> rows) {
        var result = new HashMap<String, Module>();
        for (var m : rules.installed())
            if (result.keySet().containsAll(m.dependencies())
                    && rows.stream().anyMatch(r -> r.enabled() && m.supports(r.binding(ws)))) result.put(m.key(), m);
        return result;
    }
    /** 仅返回本空间启用、依赖完整且已注册的报告能力。 */
    public List<IndustrySnapshot.Template> templates(UUID ws) {
        var rows = store.current(ws);
        var enabled = active(ws, rows);
        var result = new ArrayList<IndustrySnapshot.Template>();
        for (var row : rows) {
            var m = enabled.get(row.module());
            if (m == null) continue;
            var policy = m.policies().get(row.behavior());
            if (policy != null) result.addAll(policy.templates());
        }
        return List.copyOf(result);
    }
    /** 工具必须同时属于本次冻结定义和当前可用的原行业行为。 */
    public void requirePolicy(UUID ws, IndustrySnapshot snapshot) {
        var m = active(ws, store.current(ws)).get(snapshot.module());
        if (m == null) throw unavailable(snapshot.module());
        if (!snapshot.policy().equals(m.policies().get(snapshot.behavior())))
            throw new ExtensionFailure(EXT_INCOMPATIBLE, "原行业统计口径与当前装配不一致，请联系管理员恢复原版本");
    }
    /** 只读工具只看到允许返回的证据标识，不获得需求标题、条件值或用户提交的原话。 */
    public List<UUID> invoke(
            UUID ws,
            IndustrySnapshot snapshot,
            IndustrySnapshot.Tool tool,
            String status,
            List<UUID> evidence,
            InvocationContext context) {
        requirePolicy(ws, snapshot);
        if (!ws.equals(context.workspaceId())
                || snapshot.epoch() != context.configRevision()
                || snapshot.behavior() != context.ruleVersion()
                || !snapshot.policy().tools().contains(tool)) throw unavailable(snapshot.module());
        return rules.invoke(tool, status, evidence, context);
    }
    /** 旧行为必须仍有相同的实现，不能按当前默认版本重算。 */
    private Module require(CoverageBinding b, Map<String, Module> enabled) {
        var m = enabled.get(b.module());
        if (m == null || !m.supports(b)) throw unavailable(b.module());
        return m;
    }
    /** 判断当前空间是否持有历史绑定，防止通过改为通用类型跳过原检查。 */
    public boolean hasBindings(UUID ws) {
        return !store.current(ws).isEmpty();
    }
    /** 编辑时旧需求不能直接改成通用类型，停用需求只保留原绑定。 */
    public void bind(RequirementRevision revision, RequirementRevision prior, boolean inactive, Long expected) {
        var ws = revision.workspaceId();
        var type = revision.typeCode();
        var old = prior == null ? Optional.<CoverageBinding>empty() : store.order(ws, prior.id());
        if (old.isPresent() && !prior.typeCode().equals(type))
            throw new ExtensionFailure(EXT_CONFLICT, "已绑定行业规则的需求不能直接更换类型，请停用后新建需求");
        if (inactive) {
            old.ifPresent(b -> store.bind(ws, revision.id(), b.module(), b.epoch()));
            return;
        }
        var installed =
                rules.installed().stream().filter(m -> m.types().contains(type)).findFirst();
        if (installed.isEmpty()) {
            if (old.isPresent() || expected != null || store.owner(ws, type).isPresent()) throw unavailable(type);
            return;
        }
        var m = installed.get();
        var rows = store.current(ws);
        if (!active(ws, rows).containsKey(m.key())) throw unavailable(m.key());
        var binding = rows.stream()
                .filter(row -> row.module().equals(m.key()))
                .findFirst()
                .orElseThrow();
        if (m.qualityRule() != null
                && (revision.typeRule() == null
                        || revision.typeRule().industry() == null
                        || revision.typeRule().industry().epoch() != binding.epoch())) throw unavailable(m.key());
        if (expected == null || expected != binding.epoch())
            throw new ExtensionFailure(EXT_PREVIEW_STALE, "请重新读取行业规则，核对版本后再提交需求");
        store.bind(ws, revision.id(), m.key(), binding.epoch());
    }
    /** 行业字段与覆盖能力一起启用。已装配但未绑定的行业类型不得回退为自由字段。 */
    public Set<String> schemaTypes() {
        return rules.installed().stream()
                .filter(m -> m.qualityRule() != null)
                .flatMap(m -> m.types().stream())
                .collect(Collectors.toUnmodifiableSet());
    }
    /** 复核原有字段与专业规则，不随默认行为升级。 */
    public Module requireQuality(UUID ws, com.contentaiops.platform.domain.asset.ContentTypeRule rule) {
        var policy = rule.industry();
        var module = active(ws, store.current(ws)).get(policy.module());
        if (module == null
                || !policy.qualityRule().equals(module.qualityRule())
                || !module.behaviors().contains(policy.behavior())
                || !module.types().contains(rule.code())) throw unavailable(policy.module());
        return module;
    }
    /** 重放已成功的稳定键时仍对比原配置，不能偷换行为版本。 */
    public boolean matches(UUID ws, UUID revision, Long epoch) {
        return Objects.equals(
                store.order(ws, revision).map(CoverageBinding::epoch).orElse(null), epoch);
    }
    /** 需求录入方的当前默认规则。
     * @param key 模块键
     * @param name 模块名称
     * @param types 受约束类型
     * @param fields 可读字段
     * @param epoch 当前默认配置版本
     * @param behavior 默认行为版本
     */
    public record Choice(String key, String name, List<String> types, List<String> fields, long epoch, int behavior) {}

    /** 仅供有权的计划维护人员选择，不能用客户端声明替代真实版本。 */
    public List<Choice> choices(UUID ws) {
        var rows = store.current(ws);
        var available = active(ws, rows);
        return rows.stream()
                .filter(r -> available.containsKey(r.module()))
                .map(r -> {
                    var m = available.get(r.module());
                    return new Choice(m.key(), m.name(), m.types(), m.fields(), r.epoch(), r.behavior());
                })
                .toList();
    }
    /** 行业类型的每个清单版本必须实际入选，避免另一个合格版本掩盖多带的未核验项。 */
    public boolean permitsBundle(
            UUID ws,
            List<com.contentaiops.platform.domain.distribution.ReleaseItem> items,
            CoverageCalculation calculation) {
        var managed = new HashSet<String>();
        rules.installed().forEach(m -> managed.addAll(m.types()));
        var selected = calculation.lines().stream()
                .flatMap(line -> line.selectedVersionIds().stream())
                .collect(Collectors.toSet());
        for (var item : items) {
            if (!selected.contains(item.assetVersionId())
                    && (managed.contains(item.typeCode())
                            || store.owner(ws, item.typeCode()).isPresent())) return false;
        }
        return true;
    }
    /** 开放成功时冻结全部所需的依赖，领取不追随计划后续修订。 */
    public void opened(UUID ws, UUID plan, UUID revision) {
        store.bindRelease(ws, plan, revision);
    }
    /** 每次实际领取和下载前检查是否仍具备全部规则。 */
    public boolean available(UUID ws, UUID revision) {
        var bindings = store.release(ws, revision);
        if (bindings.isEmpty()) return true;
        var enabled = active(ws, store.current(ws));
        return bindings.stream()
                .allMatch(b -> enabled.containsKey(b.module())
                        && enabled.get(b.module()).supports(b));
    }
    /** 不影响取消、退回或撤权。 */
    public void checkOrder(UUID ws, UUID revision) {
        store.order(ws, revision).ifPresent(b -> require(b, active(ws, store.current(ws))));
    }
    /** 执行前批量解析原始绑定，候选为空也不能跳过依赖验证。 */
    public CoverageCalculation calculate(
            PreparationPlan plan,
            List<RequirementSnapshot> snapshots,
            List<CoverageCandidate> candidates,
            Set<UUID> ready,
            UUID actor,
            RequestMetadata request,
            String action,
            OffsetDateTime now,
            long qualificationEpoch,
            Map<String, Object> watermark) {
        var ws = plan.workspaceId();
        var links = store.requirements(ws, plan.id());
        if (links.isEmpty()) return CoverageCalculator.calculate(plan, snapshots, candidates, ready);
        var active = active(ws, store.current(ws));
        var bindings = new HashMap<UUID, CoverageBinding>();
        var evidence = new ArrayList<Map<String, Object>>();
        for (var link : links) {
            var b = link.binding();
            var m = require(b, active);
            bindings.put(link.revisionId(), b);
            evidence.add(Map.of(
                    "revisionId",
                    link.revisionId().toString(),
                    "rule",
                    b.rule(),
                    "behavior",
                    b.behavior(),
                    "epoch",
                    b.epoch(),
                    "version",
                    m.version(),
                    "digest",
                    m.digest()));
        }
        var activeTypes = snapshots.stream()
                .filter(s -> s.requirement().status() == RequirementStatus.ACTIVE)
                .map(RequirementSnapshot::revision)
                .collect(Collectors.toMap(RequirementRevision::id, RequirementRevision::typeCode));
        for (var link : links) {
            var m = active.get(link.module());
            if (!ws.equals(link.workspaceId())
                    || !activeTypes.containsKey(link.revisionId())
                    || !m.types().contains(activeTypes.get(link.revisionId()))) throw unavailable(link.module());
        }
        var deadline = Instant.now().plusSeconds(BUDGET_SECONDS);
        var counts = new TreeMap<String, Integer>();
        var calculation = CoverageCalculator.calculate(plan, snapshots, candidates, ready, (revision, candidate) -> {
            var binding = bindings.get(revision.id());
            if (binding == null) return null;
            var module = active.get(binding.module());
            if (!module.types().contains(revision.typeCode())
                    || !revision.workspaceId().equals(ws)) throw unavailable(binding.module());
            if (candidate.publication() == null || !candidate.publication().covers(plan.publicationScope()))
                return CoverageReason.LICENSE_SCOPE_MISMATCH;
            var context = new InvocationContext(
                    ws,
                    actor.toString(),
                    action,
                    plan.id(),
                    qualificationEpoch,
                    "zh-CN",
                    plan.timezone(),
                    now.toInstant(),
                    binding.behavior(),
                    binding.epoch(),
                    request.traceId(),
                    deadline);
            var decision = rules.evaluate(
                    binding,
                    new Requirement(revision.id(), revision.typeCode(), filter(revision.matchFields(), module)),
                    new Candidate(
                            candidate.versionId(), filter(candidate.content().businessFields(), module)),
                    context);
            counts.merge(
                    binding.rule() + "/" + binding.behavior() + "/" + decision.verdict() + "/" + decision.reason(),
                    1,
                    Integer::sum);
            return switch (decision.verdict()) {
                case MATCH -> null;
                case NO_MATCH -> CoverageReason.INDUSTRY_MISMATCH;
                case REVIEW -> CoverageReason.INDUSTRY_REVIEW;
            };
        });
        watermark.put("industryRules", evidence);
        watermark.put("industryDecisions", counts);
        if (!"COVERAGE_RUN".equals(action)) return calculation;
        // 旧纯覆盖修订不曾签收字段用途，升级时保留原结果，待修订后再纳入维度统计。
        var revisions = snapshots.stream()
                .map(RequirementSnapshot::revision)
                .collect(Collectors.toMap(RequirementRevision::id, r -> r));
        var partitions = new LinkedHashMap<CoverageBinding, List<CoverageLine>>();
        for (var line : calculation.lines()) {
            var b = bindings.get(line.requirementRevisionId());
            if (b == null) continue;
            var policy = active.get(b.module()).policies().get(b.behavior());
            if (policy == null) continue;
            var rule = revisions.get(line.requirementRevisionId()).typeRule();
            if (!policy.dimensions().isEmpty() && (rule == null || rule.industry() == null)) continue;
            partitions.computeIfAbsent(b, ignored -> new ArrayList<>()).add(line);
        }
        var results = new ArrayList<IndustrySnapshot>();
        partitions.forEach((b, lines) -> {
            var m = active.get(b.module());
            results.add(IndustrySnapshot.calculate(
                    m.key(), m.name(), b.epoch(), b.behavior(), m.policies().get(b.behavior()), lines, revisions));
        });
        if (!results.isEmpty()) watermark.put("industrySnapshots", results.size());
        return new CoverageCalculation(calculation.lines(), calculation.summary(), results);
    }
    /** 不传标题、附件、账号、许可和未列入装配清单的业务字段。 */
    private Map<String, String> filter(Map<String, String> input, Module module) {
        return input.entrySet().stream()
                .filter(e -> module.fields().contains(e.getKey()))
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
    }
}
