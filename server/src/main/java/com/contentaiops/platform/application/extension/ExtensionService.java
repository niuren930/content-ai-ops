package com.contentaiops.platform.application.extension;

import static com.contentaiops.platform.application.extension.ExtensionFailure.Code.*;

import com.contentaiops.platform.application.audit.*;
import com.contentaiops.platform.application.command.CommandIdempotencyService;
import com.contentaiops.platform.application.error.ApplicationExceptions.*;
import com.contentaiops.platform.application.port.out.extension.ExtensionRepository;
import com.contentaiops.platform.application.port.out.extension.ExtensionRepository.*;
import com.contentaiops.platform.application.port.out.extension.IndustryRules;
import com.contentaiops.platform.application.port.out.extension.IndustryRules.Module;
import com.contentaiops.platform.application.port.out.planning.PlanningRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.command.CommandOperation;
import com.contentaiops.platform.domain.extension.CoverageBinding;
import com.contentaiops.platform.domain.extension.CoverageBinding.Action;
import com.contentaiops.platform.domain.workspace.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.*;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 管理本空间的行业能力及预检。 */
@Service
public class ExtensionService {
    /** 已批准装配。 */
    private final IndustryRules rules;
    /** 预检和绑定记录。 */
    private final ExtensionRepository store;
    /** 管理权限。 */
    private final WorkspaceAccessService access;
    /** 空间资格锁。 */
    private final WorkspaceRepository spaces;
    /** 业务水位。 */
    private final PlanningRepository planning;
    /** 成功回执。 */
    private final CommandIdempotencyService commands;
    /** 操作审计。 */
    private final AuditService audit;
    /** 结构化编码。 */
    private final ObjectMapper json;
    /** 服务端时钟。 */
    private final Clock clock;
    /** 注入管理本空间的行业能力及预检所需依赖。 */
    public ExtensionService(
            IndustryRules rules,
            ExtensionRepository store,
            WorkspaceAccessService access,
            WorkspaceRepository spaces,
            PlanningRepository planning,
            CommandIdempotencyService commands,
            AuditService audit,
            ObjectMapper json,
            Clock clock) {
        this.rules = rules;
        this.store = store;
        this.access = access;
        this.spaces = spaces;
        this.planning = planning;
        this.commands = commands;
        this.audit = audit;
        this.json = json;
        this.clock = clock;
    }
    /** 管理员可见的装配和当前空间状态。
     * @param key 扩展键
     * @param name 业务名称
     * @param version 已安装代码版本，缺席时为上次绑定版本
     * @param rule 能力键
     * @param behaviors 可选行为版本
     * @param types 受影响的需求类型
     * @param fields 规则读取字段
     * @param dependencies 前置模块
     * @param status 启用、停用、未安装或依赖异常
     * @param epoch 当前空间绑定代次
     * @param behavior 当前或上次默认行为
     * @param tools 已核准的证据查询用途
     * @param metrics 支持的统计名称
     * @param reports 支持的报告名称
     * @param qualityRule 专业检查键，旧模块为空
     * @param changedAt 最近变更时刻
     */
    public record Description(
            String key,
            String name,
            String version,
            String rule,
            List<Integer> behaviors,
            List<String> types,
            List<String> fields,
            List<String> dependencies,
            String status,
            long epoch,
            Integer behavior,
            OffsetDateTime changedAt,
            String qualityRule,
            List<String> metrics,
            List<String> reports,
            List<String> tools) {}
    /** 本次确认的完整参数和影响。
     * @param previewId 一次性确认标识
     * @param key 模块键
     * @param action 变更操作
     * @param behavior 目标行为
     * @param epoch 期待的配置版本
     * @param expiresAt 确认截止时间
     * @param requirements 涉及的当前有效需求
     * @param orders 在途制作单
     * @param releases 开放或待开放清单
     * @param blockers 本次阻断原因
     */
    public record Plan(
            UUID previewId,
            String key,
            Action action,
            int behavior,
            long epoch,
            OffsetDateTime expiresAt,
            long requirements,
            long orders,
            long releases,
            List<String> blockers) {}
    /** 成功操作回执，重发按原变更返回。
     * @param key 模块键
     * @param epoch 实际生成的代次
     * @param behavior 确认的规则版本
     * @param enabled 当时是否启用
     * @param previewId 审计对象及预检标识
     */
    public record Receipt(String key, long epoch, int behavior, boolean enabled, UUID previewId) {}

    /** 预检只在短时内有效。 */
    private static final int VALID_MINUTES = 10;
    /** 空间成员管理员不能借启用操作获得业务读写权限。 */
    private WorkspaceMembership admin(AuditContext c) {
        return access.require(
                        c.workspaceId(), c.actorUserId(), WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, c.request())
                .membership();
    }
    /** 读取安装键和当前工作空间的配置，缺席时仅显示原绑定。 */
    @Transactional(readOnly = true)
    public List<Description> list(AuditContext c) {
        admin(c);
        return describe(c.workspaceId());
    }
    /** 依赖按拓扑顺序判定。 */
    private List<Description> describe(UUID ws) {
        var rows = new TreeMap<String, Current>();
        store.current(ws).forEach(r -> rows.put(r.module(), r));
        var result = new ArrayList<Description>();
        var available = new HashSet<String>();
        for (var m : rules.installed()) {
            var row = rows.remove(m.key());
            String status = row == null || !row.enabled()
                    ? "DISABLED"
                    : m.supports(row.binding(ws)) && available.containsAll(m.dependencies())
                            ? "ENABLED"
                            : "INCOMPATIBLE";
            if (status.equals("ENABLED")) available.add(m.key());
            result.add(new Description(
                    m.key(),
                    m.name(),
                    m.version(),
                    m.rule(),
                    m.behaviors(),
                    m.types(),
                    m.fields(),
                    m.dependencies(),
                    status,
                    row == null ? 0 : row.epoch(),
                    row == null ? null : row.behavior(),
                    row == null ? null : row.changedAt(),
                    m.qualityRule(),
                    m.policies().values().stream()
                            .flatMap(p -> p.formulas().stream())
                            .map(f -> f.label())
                            .distinct()
                            .toList(),
                    m.policies().values().stream()
                            .flatMap(p -> p.templates().stream())
                            .map(t -> t.title())
                            .distinct()
                            .toList(),
                    m.policies().values().stream()
                            .flatMap(p -> p.tools().stream())
                            .map(t -> t.description())
                            .distinct()
                            .toList()));
        }
        for (var row : rows.values())
            result.add(new Description(
                    row.module(),
                    row.module(),
                    row.version(),
                    row.rule(),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    "MISSING",
                    row.epoch(),
                    row.behavior(),
                    row.changedAt(),
                    null,
                    List.of(),
                    List.of(),
                    List.of()));
        return List.copyOf(result);
    }
    /** 当前装配之外的键不可启用。 */
    private Module module(String key) {
        return rules.installed().stream()
                .filter(m -> m.key().equals(key))
                .findFirst()
                .orElseThrow(() -> new NotFound("当前部署未安装此模块"));
    }
    /** 先核对权限，等待资格锁后重新校验。 */
    private WorkspaceMembership lock(AuditContext c) {
        admin(c);
        spaces.lockQualification(c.workspaceId());
        return admin(c);
    }
    /** 预检影响和内部防重放摘要，一并计算且不对外返回对象标识。 */
    private record Check(Plan plan, String fingerprint) {}
    /** 配置变更必须绑定实际装配、权限、资格水位和在途任务版本。 */
    private Check check(
            AuditContext c,
            WorkspaceMembership member,
            Module m,
            Action action,
            int behavior,
            long expected,
            UUID id,
            OffsetDateTime expires) {
        var ws = c.workspaceId();
        var rows = store.current(ws);
        var current = rows.stream()
                .filter(r -> r.module().equals(m.key()))
                .findFirst()
                .map(r -> r.binding(ws))
                .orElse(null);
        long epoch = current == null ? 0 : current.epoch();
        if (epoch != expected) throw new ExtensionFailure(STALE_VERSION, "行业配置已变化，请刷新后重新预检");
        var impact = store.impact(ws, m.key(), serialize(m.types()));
        var blockers = new ArrayList<String>();
        var types = spaces.contentTypes(ws).stream()
                .filter(t -> m.types().contains(t.code()))
                .sorted(Comparator.comparing(t -> t.code()))
                .toList();
        if (m.qualityRule() != null
                && types.stream()
                        .anyMatch(t ->
                                t.industry() == null || !t.industry().module().equals(m.key())))
            blockers.add("存在同名自定义资料类型，不能覆盖已有字段和审核要求");
        if (types.stream()
                .anyMatch(t ->
                        t.industry() != null && !Objects.equals(t.industry().qualityRule(), m.qualityRule())))
            blockers.add("原有专业检查不可移除或替换");
        if (!action.allowed(current, behavior) || !m.behaviors().contains(behavior)) blockers.add("当前状态或目标规则版本不支持此操作");
        if (action != Action.DISABLE) {
            if (action == Action.ENABLE && current != null)
                for (var original : store.originalPolicies(ws, m.key())) {
                    try {
                        var policy = json.readValue(
                                original.policy(),
                                com.contentaiops.platform.domain.planning.IndustrySnapshot.Policy.class);
                        if (!policy.equals(m.policies().get(original.behavior())))
                            blockers.add("请先恢复原行业统计口径 v" + original.behavior());
                    } catch (java.io.IOException ex) {
                        throw new ExtensionFailure(EXT_INCOMPATIBLE, "原统计口径不可读");
                    }
                }
            if (!member.enabledFeatures().contains(WorkspaceFeature.PLANNING)) blockers.add("请先开启计划与缺口功能");
            if (impact.unbound() > 0) blockers.add("存在未绑定的同类型需求，请先停用这些需求，再按行业规则创建修订");
            var enabled = describe(ws).stream()
                    .filter(d -> d.status().equals("ENABLED"))
                    .map(Description::key)
                    .toList();
            if (!enabled.containsAll(m.dependencies())) blockers.add("请先启用所需的前置模块");
        } else if (rows.stream()
                .anyMatch(r -> r.enabled() && module(r.module()).dependencies().contains(m.key())))
            blockers.add("请先停用依赖此模块的其他行业能力");
        var plan = new Plan(
                id,
                m.key(),
                action,
                behavior,
                epoch,
                expires,
                impact.requirements(),
                impact.orders(),
                impact.releases(),
                List.copyOf(blockers));
        var rights = Arrays.stream(WorkspacePermission.values())
                .filter(member::allows)
                .toList();
        var input = List.of(
                ws,
                c.actorUserId(),
                member.lockVersion(),
                rights,
                spaces.findById(ws).orElseThrow().lockVersion(),
                planning.inputEpoch(ws),
                rules.installed(),
                types,
                rows.stream().map(r -> List.of(r.module(), r.epoch())).toList(),
                action,
                m.key(),
                behavior,
                impact,
                blockers);
        try {
            return new Check(
                    plan,
                    HexFormat.of()
                            .formatHex(MessageDigest.getInstance("SHA-256")
                                    .digest(serialize(input).getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
    /** 仅编码有序的服务端数据。 */
    private String serialize(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("行业预检编码失败");
        }
    }
    /** 预检不变更任何业务规则。 */
    @Transactional
    public Plan preview(AuditContext c, String key, Action action, int behavior, long expected) {
        var member = lock(c);
        var m = module(key);
        var now = OffsetDateTime.now(clock);
        var id = UUID.randomUUID();
        var expires = now.plusMinutes(VALID_MINUTES);
        var check = check(c, member, m, action, behavior, expected, id, expires);
        store.clean(c.workspaceId(), now);
        store.save(new Preview(
                c.workspaceId(),
                id,
                c.actorUserId(),
                key,
                action,
                behavior,
                expected,
                check.fingerprint(),
                expires,
                null));
        audit.recordSuccess(c, AuditAction.INDUSTRY_PREVIEW, "IndustryPreview", id);
        return check.plan();
    }
    /** 预检失效统一处理，禁止跨用户探测。 */
    private ExtensionFailure stale() {
        return new ExtensionFailure(EXT_PREVIEW_STALE, "预检已失效，请重新核对受影响范围");
    }
    /** 先核对当前资格，再重放本人成功操作。首次执行须复核原快照与并发条件。 */
    @Transactional
    public Receipt confirm(AuditContext c, String key, Action action, UUID id, String etag, UUID requestKey) {
        var member = lock(c);
        var ws = c.workspaceId();
        var user = c.actorUserId();
        if (etag == null) throw new ExtensionFailure(PRECONDITION_REQUIRED, "请使用预检返回的 If-Match 版本确认");
        var result = commands.execute(
                ws,
                user,
                CommandOperation.INDUSTRY_CHANGE,
                requestKey,
                List.of(id, key, action, etag),
                c.request(),
                () -> {
                    var p = store.preview(ws, user, id).orElseThrow(this::stale);
                    if (!p.module().equals(key) || p.action() != action || p.confirmedEpoch() != null) throw stale();
                    if (!etag.equals("\"" + p.expectedEpoch() + "\""))
                        throw new ExtensionFailure(STALE_VERSION, "预检版本不匹配，请刷新");
                    var m = module(key);
                    var checked = check(c, member, m, action, p.behavior(), p.expectedEpoch(), id, p.expiresAt());
                    if (!checked.fingerprint().equals(p.fingerprint())) throw stale();
                    if (!checked.plan().blockers().isEmpty())
                        throw new ExtensionFailure(
                                EXT_CONFLICT, checked.plan().blockers().getFirst());
                    var next = new CoverageBinding(
                            ws,
                            key,
                            p.expectedEpoch() + 1,
                            m.version(),
                            m.digest(),
                            m.rule(),
                            p.behavior(),
                            action != Action.DISABLE);
                    var now = OffsetDateTime.now(clock);
                    store.append(next, serialize(m.types()), user, now);
                    // 与规则代次共同提交，导入、版本登记和派单始终读同一个类型目录。
                    if (m.qualityRule() != null)
                        for (var type : m.types()) {
                            int revision = spaces.contentType(ws, type)
                                    .map(t -> t.revision() + 1)
                                    .orElse(1);
                            spaces.appendContentType(ws, rules.schema(next, type, revision), user);
                        }
                    if (store.consume(ws, user, id, next.epoch(), now) != 1) throw stale();
                    audit.recordSuccess(c, AuditAction.INDUSTRY_CHANGE, "IndustryPreview", id);
                    return id;
                });
        var p = store.preview(ws, user, result).orElseThrow(this::stale);
        return new Receipt(key, p.confirmedEpoch(), p.behavior(), p.action() != Action.DISABLE, id);
    }
}
