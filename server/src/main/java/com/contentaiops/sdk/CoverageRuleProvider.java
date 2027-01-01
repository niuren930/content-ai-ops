package com.contentaiops.sdk;

import java.util.*;

/** 纯匹配规则，无法增加候选、访问原件或改写平台计数。 */
@FunctionalInterface
public interface CoverageRuleProvider {
    /** 每对已获准的需求和候选最多返回一个结论。 */
    Decision evaluate(Requirement requirement, Candidate candidate, InvocationContext context);
    /** 单个有效需求的最小事实。
     * @param revisionId 不可变修订
     * @param typeCode 资料类型
     * @param fields 获准读取的匹配条件
     */
    public record Requirement(UUID revisionId, String typeCode, Map<String, String> fields) {
        /** 拒绝修改原始需求。 */
        public Requirement {
            fields = Map.copyOf(fields);
        }
    }

    /** 核心已核验资格的单个版本。
     * @param versionId 版本指针
     * @param fields 获准读取的业务字段
     */
    public record Candidate(UUID versionId, Map<String, String> fields) {
        /** 不允许更改宿主候选。 */
        public Candidate {
            fields = Map.copyOf(fields);
        }
    }

    /** 待复核与确定不符均不计入覆盖。 */
    enum Verdict {
        /** 符合附加条件。 */
        MATCH,
        /** 明确不符。 */
        NO_MATCH,
        /** 需要补充证据。 */
        REVIEW
    }
    /** 返回结构化判断，证据字段只能指向输入白名单。
     * @param verdict 行业结论
     * @param reason 稳定原因码
     * @param evidence 对应字段键
     */
    public record Decision(Verdict verdict, String reason, List<String> evidence) {
        /** 仅保留不可变证据。 */
        public Decision {
            evidence = List.copyOf(evidence);
        }
    }
}
