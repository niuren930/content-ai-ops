package com.contentaiops.testkit;

import com.contentaiops.sdk.CoverageRuleProvider;
import com.contentaiops.sdk.CoverageRuleProvider.*;
import com.contentaiops.sdk.InvocationContext;
import com.contentaiops.sdk.QualityRuleProvider;
import java.time.Instant;
import java.util.*;

/** 在行业工程内运行的确定性验证，不需要数据库或平台内部代码。 */
public final class RuleContract {
    /** 测试工具不参与宿主装配。 */
    private RuleContract() {}

    /** 对两个合法性不同的输入分别核对问题定位、主体和行为版本，重复调用必须稳定。 */
    public static void quality(QualityRuleProvider rule, int version, String type, String key,
            String field, String valid, String invalid) {
        var time = Instant.parse("2026-01-01T00:00:00Z");
        for (String stage : List.of("SUBMIT", "APPROVE", "PUBLISH")) {
            var context = new InvocationContext(UUID.randomUUID(), "合成操作人", stage, UUID.randomUUID(),
                    1, "zh-CN", "UTC", time, version, 1, "sample", time.plusSeconds(3));
            for (var entry : Map.of(valid, "REVIEW", invalid, "BLOCK").entrySet()) {
                var input = Map.of(field, entry.getKey());
                var result = rule.check(input, type, context);
                if (result.size() != 1 || !result.equals(rule.check(input, type, context)))
                    throw new AssertionError("专业检查结果不稳定");
                var issue = result.getFirst();
                if (!issue.key().equals(key) || !issue.evidence().equals(field) || !issue.subjectId().equals(context.scopeRef())
                        || issue.templateRevision() != version || !issue.severity().equals(entry.getValue()) || issue.suggestedFix().isBlank())
                    throw new AssertionError("行业检查主体、结果或修复建议错误");
            }
        }
    }

    /** 同一候选重复、倒序和换空间调用，检查结果与证据稳定。 */
    public static void check(CoverageRuleProvider rule, int version, String type,
            Map<String, String> requested, List<Map<String, String>> candidates, List<Verdict> expected) {
        if (candidates.isEmpty() || candidates.size() != expected.size()) throw new AssertionError("固定样例不完整");
        var req = new Requirement(UUID.randomUUID(), type, requested);
        var items = candidates.stream().map(fields -> new Candidate(UUID.randomUUID(), fields)).toList();
        var results = new HashMap<UUID, Decision>();
        var time = Instant.parse("2026-01-01T00:00:00Z");
        for (int pass = 0; pass < 2; pass++) {
            var context = new InvocationContext(UUID.randomUUID(), "合成操作人", "COVERAGE_RUN", UUID.randomUUID(),
                    1, "zh-CN", "UTC", time, version, 1, "sample", time.plusSeconds(3));
            for (int i = 0; i < items.size(); i++) {
                int index = pass == 0 ? i : items.size() - i - 1;
                var item = items.get(index);
                var decision = rule.evaluate(req, item, context);
                if (decision == null || decision.verdict() != expected.get(index)
                        || !decision.reason().matches("[A-Z][A-Z0-9_]{0,63}")
                        || decision.evidence().stream().anyMatch(k -> !item.fields().containsKey(k) && !requested.containsKey(k))
                        || !decision.equals(rule.evaluate(req, item, context))) {
                    throw new AssertionError("行业判定或证据错误，样例序号 " + index);
                }
                if (pass == 0) results.put(item.versionId(), decision);
                else if (!results.get(item.versionId()).equals(decision)) throw new AssertionError("判定依赖输入顺序或缓存");
            }
        }
    }
}
