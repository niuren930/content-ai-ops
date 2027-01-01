package com.contentaiops.platform.application.extension;

import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions.*;
import com.contentaiops.platform.application.port.out.extension.IndustryRules;
import com.contentaiops.platform.application.port.out.extension.QualityRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.domain.asset.*;
import com.contentaiops.platform.domain.workorder.*;
import com.contentaiops.sdk.InvocationContext;
import com.contentaiops.sdk.QualityRuleProvider.Finding;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.*;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;

/** 校验已授权的行业内容并保存不可变检查依据。 */
@Service
public class IndustryQuality {
    /** 当前空间与原规则资格。 */
    private final CoverageExtensions bindings;
    /** 经装配批准的实现。 */
    private final IndustryRules rules;
    /** 受控记录。 */
    private final QualityRepository store;
    /** 空间时区。 */
    private final WorkspaceRepository spaces;
    /** 服务端时刻。 */
    private final Clock clock;
    /** 固定结构记录。 */
    private final ObjectMapper json;
    /** 注入校验已授权的行业内容并保存不可变检查依据所需依赖。 */
    public IndustryQuality(
            CoverageExtensions bindings,
            IndustryRules rules,
            QualityRepository store,
            WorkspaceRepository spaces,
            Clock clock,
            ObjectMapper json) {
        this.bindings = bindings;
        this.rules = rules;
        this.store = store;
        this.spaces = spaces;
        this.clock = clock;
        this.json = json;
    }
    /** 每次检查最多等待三秒。 */
    private static final int LIMIT_SECONDS = 3;
    /** 受控状态动作，拒绝、撤回和取消不依赖专业检查。 */
    public enum Stage {
        /** 提交审核。 */
        SUBMIT,
        /** 批准当前版本。 */
        APPROVE,
        /** 正式入库。 */
        PUBLISH
    }
    /** 仅展示原检查结果和口径，不重新执行其他版本的规则。
     * @param action 动作
     * @param checkedAt 完成时间
     * @param epoch 配置代次
     * @param rule 质量规则键
     * @param findings 经过结构校验的问题
     */
    public record History(String action, OffsetDateTime checkedAt, long epoch, String rule, List<Finding> findings) {}
    /** 已绑定的资产不可通过省略前序标识或通用类型绕过检查。 */
    public void verifyType(UUID ws, UUID asset, String type) {
        if (asset != null
                && store.ownedType(ws, asset).filter(t -> !t.equals(type)).isPresent())
            throw new Conflict("已绑定行业类型的资产不能直接改为其他类型");
    }
    /** 未激活的行业类型不得按自由字段登记。 */
    public void validateRegistration(UUID ws, UUID asset, VersionContent input, ContentTypeRule rule) {
        verifyType(ws, asset, input.typeCode());
        input.requireBinding(rule);
        if (rule != null && rule.industry() != null) {
            if (!rule.enabled()) throw new Conflict("行业类型已停用，请联系空间管理员");
            bindings.requireQuality(ws, rule);
        } else if (bindings.schemaTypes().contains(input.typeCode())) throw new Conflict("请先启用对应行业模块并核对字段");
    }
    /** 与草稿或制作发布同事务创建，不接受客户端指定绑定信息。 */
    public void bind(AssetVersion version) {
        var rule = version.content().typeRule();
        if (rule == null || rule.industry() == null) return;
        var p = rule.industry();
        store.bind(
                version.workspaceId(),
                version.assetId(),
                version.id(),
                rule.code(),
                p.module(),
                p.epoch(),
                p.qualityRule());
    }
    /** 审核与发布不按新默认版本重算。 */
    public void version(AssetVersion v, Stage stage, UUID actor, RequestMetadata request) {
        var content = v.content();
        verifyType(v.workspaceId(), v.assetId(), content.typeCode());
        var rule = content.typeRule();
        if (rule == null || rule.industry() == null) {
            if (bindings.schemaTypes().contains(content.typeCode())) throw new Conflict("此旧稿缺少行业字段绑定，请按当前规则登记新版本");
            return;
        }
        check(
                v.workspaceId(),
                v.id(),
                false,
                rule,
                content.businessFields(),
                content.acceptanceItems(),
                stage,
                actor,
                request);
    }
    /** 制作单中冻结的类型是唯一的字段来源，普通类型仍沿用原交付内容。 */
    public void delivery(WorkOrder order, DeliverableVersion d, Stage stage, UUID actor, RequestMetadata request) {
        var rule = order.typeRule();
        if (rule == null || rule.industry() == null) {
            if (bindings.schemaTypes().contains(order.typeCode())) throw new Conflict("制作单缺少行业绑定，请先修订原需求");
            return;
        }
        if (stage == Stage.SUBMIT) store.delivery(order.workspaceId(), d.id(), encode(d.businessFields()));
        check(
                order.workspaceId(),
                d.id(),
                true,
                rule,
                d.businessFields(),
                order.acceptanceItems(),
                stage,
                actor,
                request);
    }
    /** 规则只接收结构化字段。只记录已提交的检查，拒绝时返回可修复原因。 */
    private void check(
            UUID ws,
            UUID subject,
            boolean delivery,
            ContentTypeRule rule,
            Map<String, String> fields,
            List<String> checks,
            Stage stage,
            UUID actor,
            RequestMetadata request) {
        var p = rule.industry();
        var module = bindings.requireQuality(ws, rule);
        // 制作单批准后无法再交新稿，提前要求补齐入库字段，仍可退回原稿。
        rule.requireStage(fields, stage == Stage.PUBLISH || (delivery && stage == Stage.APPROVE));
        if (!checks.contains(ContentTypeRule.INDUSTRY_CHECK)) throw new Conflict("缺少行业审核项，请重新登记");
        var approved = rules.schema(
                new com.contentaiops.platform.domain.extension.CoverageBinding(
                        ws,
                        p.module(),
                        p.epoch(),
                        module.version(),
                        module.digest(),
                        module.rule(),
                        p.behavior(),
                        true),
                rule.code(),
                rule.revision());
        if (!approved.equals(rule)) throw new Conflict("原行业字段与当前实现不一致，请联系管理员恢复兼容版本");
        var normalized = rule.normalize(fields);
        var now = OffsetDateTime.now(clock);
        var zone = spaces.findById(ws).orElseThrow().timezone();
        var context = new InvocationContext(
                ws,
                actor.toString(),
                stage.name(),
                subject,
                rule.revision(),
                "zh-CN",
                zone,
                now.toInstant(),
                p.behavior(),
                p.epoch(),
                request.traceId(),
                Instant.now().plusSeconds(LIMIT_SECONDS));
        var results = rules.check(p.qualityRule(), normalized, rule.code(), context);
        for (var finding : results)
            if ("BLOCK".equals(finding.severity()))
                throw new Conflict("行业检查未通过 · " + finding.evidence() + " · " + finding.suggestedFix());
        var input = encode(List.of(rule.code(), rule.revision(), stage.name(), subject, new TreeMap<>(normalized)));
        store.record(new QualityRepository.Check(
                ws,
                UUID.randomUUID(),
                delivery ? null : subject,
                delivery ? subject : null,
                p.module(),
                p.epoch(),
                p.qualityRule(),
                stage.name(),
                actor,
                now,
                digest(input),
                module.digest(),
                encode(results)));
    }
    /** 已授权的原始版本记录才能查询此历史。 */
    public List<History> history(UUID ws, UUID version) {
        return store.history(ws, version).stream().map(this::historyEntry).toList();
    }
    /** 同一制作单的历史按不可变稿件标识分组，返工时不串用结论。 */
    public Map<UUID, List<History>> deliveries(UUID ws, UUID order) {
        return store.deliveries(ws, order).stream()
                .collect(java.util.stream.Collectors.groupingBy(
                        QualityRepository.Check::deliverableId,
                        java.util.stream.Collectors.mapping(
                                this::historyEntry, java.util.stream.Collectors.toUnmodifiableList())));
    }
    /** 只返回审核人需要的检查事实。 */
    private History historyEntry(QualityRepository.Check row) {
        try {
            return new History(
                    row.action(),
                    row.checkedAt(),
                    row.epoch(),
                    row.rule(),
                    List.of(json.readValue(row.findings(), Finding[].class)));
        } catch (java.io.IOException e) {
            throw new IllegalStateException("行业检查记录不可读");
        }
    }
    /** 规范结构不包含业务原文。 */
    private String encode(Object input) {
        try {
            return json.writeValueAsString(input);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("无法保存行业检查记录");
        }
    }
    /** 只对本次检查实际使用的字段和版本取摘要。 */
    private String digest(String text) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256")
                            .digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
