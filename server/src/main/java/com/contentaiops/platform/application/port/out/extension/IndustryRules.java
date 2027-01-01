package com.contentaiops.platform.application.port.out.extension;

import com.contentaiops.platform.domain.asset.ContentTypeRule;
import com.contentaiops.platform.domain.extension.CoverageBinding;
import com.contentaiops.platform.domain.planning.IndustrySnapshot;
import com.contentaiops.sdk.CoverageRuleProvider.*;
import com.contentaiops.sdk.InvocationContext;
import com.contentaiops.sdk.QualityRuleProvider.Finding;
import java.util.*;

/** 只提供装配时批准的受信规则，不从用户请求加载类。 */
public interface IndustryRules {
    /** 已核验的模块描述，首版每个模块一个覆盖能力，可实现多个行为版本。
     * @param key 稳定键
     * @param name 业务名称
     * @param version 代码版本
     * @param digest 代码摘要
     * @param rule 规则键
     * @param behaviors 可用版本
     * @param types 受约束的需求类型
     * @param fields 最少可用字段
     * @param dependencies 必需模块
     * @param policies 按行为版本编译完成的行业指标与报告模板
     * @param qualityRule 质量检查稳定键，仅覆盖的旧模块为空
     */
    public record Module(
            String key,
            String name,
            String version,
            String digest,
            String rule,
            List<Integer> behaviors,
            List<String> types,
            List<String> fields,
            List<String> dependencies,
            String qualityRule,
            Map<Integer, IndustrySnapshot.Policy> policies) {
        /** 只暴露不可变描述。 */
        public Module {
            policies = Collections.unmodifiableMap(new TreeMap<>(policies));
            behaviors = List.copyOf(behaviors);
            types = List.copyOf(types);
            fields = List.copyOf(fields);
            dependencies = List.copyOf(dependencies);
        }
        /** 必须保有原键和原行为，不能退回默认版本。 */
        public boolean supports(CoverageBinding b) {
            return key.equals(b.module()) && rule.equals(b.rule()) && behaviors.contains(b.behavior());
        }
    }

    /** 返回按依赖顺序核验的只读清单。 */
    List<Module> installed();
    /** 根据装配中的行业定义生成待保存的类型修订。 */
    ContentTypeRule schema(CoverageBinding binding, String type, int revision);
    /** 只检查冻结的行业字段，不能直接修改业务状态。 */
    List<Finding> check(String rule, Map<String, String> fields, String template, InvocationContext context);
    /** 行业查询只可从本次已授权的证据集合返回标识，不能扩展查询范围。 */
    List<UUID> invoke(IndustrySnapshot.Tool tool, String status, List<UUID> allowed, InvocationContext context);
    /** 已经通过资格筛选的候选才能进入此端口。 */
    Decision evaluate(CoverageBinding binding, Requirement requirement, Candidate candidate, InvocationContext context);
}
