package com.contentaiops.platform.infrastructure.extension;

import com.contentaiops.platform.application.port.out.extension.IndustryRules;
import com.contentaiops.platform.domain.asset.ContentTypeRule;
import com.contentaiops.platform.domain.extension.CoverageBinding;
import com.contentaiops.platform.infrastructure.mapper.AssemblyMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/** 在接受流量和运行调度器之前检查全部有效绑定，不输出客户标识或业务数据。 */
@Component
public final class AssemblyCheck implements SmartInitializingSingleton {
    /** 当前部署内的规则目录。 */
    private final IndustryRules rules;
    /** 数据库内仍在使用的规则版本。 */
    private final AssemblyMapper mapper;
    /** 复用持久化快照格式。 */
    private final ObjectMapper json;
    /** 宿主只使用校验后的显式装配。 */
    public AssemblyCheck(IndustryRules rules, AssemblyMapper mapper, ObjectMapper json) {
        this.json = json;
        this.rules = rules;
        this.mapper = mapper;
    }
    /** 不允许缺少在用行为、类型或同空间依赖的候选实例进入就绪状态。 */
    @Override
    public void afterSingletonsInstantiated() {
        var installed = rules.installed();
        var references = mapper.required();
        var enabled = new HashMap<UUID, Set<String>>();
        for (var ref : references)
            enabled.computeIfAbsent(ref.workspaceId(), ignored -> new HashSet<>())
                    .add(ref.module());
        for (var ref : references) {
            if (installed.stream()
                    .noneMatch(m -> m.key().equals(ref.module())
                            && m.rule().equals(ref.rule())
                            && m.behaviors().contains(ref.behavior())
                            && (ref.typeCode() == null || m.types().contains(ref.typeCode()))
                            && (ref.qualityRule() == null || ref.qualityRule().equals(m.qualityRule()))
                            && enabled.get(ref.workspaceId()).containsAll(m.dependencies())
                            && compatible(m, ref)))
                throw new IllegalStateException(
                        "EXT_INCOMPATIBLE 当前部署缺少在用的行业规则或依赖 · " + ref.rule() + " v" + ref.behavior());
        }
        if (!references.isEmpty())
            for (var original : mapper.originalPolicies()) {
                try {
                    var policy = json.readValue(
                            original.policy(), com.contentaiops.platform.domain.planning.IndustrySnapshot.Policy.class);
                    if (installed.stream()
                            .noneMatch(m -> m.key().equals(original.module())
                                    && policy.equals(m.policies().get(original.behavior()))))
                        throw new IllegalStateException(
                                "EXT_INCOMPATIBLE 原行业统计口径缺失或不一致 · " + original.module() + " v" + original.behavior());
                } catch (java.io.IOException failure) {
                    throw new IllegalStateException("EXT_INCOMPATIBLE 行业统计口径不可读");
                }
            }
    }
    /** 同名规则若改动原行为的字段或使用权限，必须恢复兼容实现。 */
    private boolean compatible(IndustryRules.Module module, AssemblyMapper.Required ref) {
        if (ref.qualityRule() == null) return true;
        try {
            var frozen = json.readValue(ref.definition(), ContentTypeRule.class);
            if (frozen == null || frozen.industry() == null) return false;
            var binding = new CoverageBinding(
                    ref.workspaceId(),
                    ref.module(),
                    frozen.industry().epoch(),
                    module.version(),
                    module.digest(),
                    ref.rule(),
                    ref.behavior(),
                    true);
            return frozen.equals(rules.schema(binding, ref.typeCode(), frozen.revision()));
        } catch (java.io.IOException | IllegalArgumentException ex) {
            return false;
        }
    }
}
