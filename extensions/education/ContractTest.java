package example.education;

import com.contentaiops.sdk.CoverageRuleProvider.Verdict;
import com.contentaiops.testkit.RuleContract;
import java.util.*;

/** 固定合成样例，不读取宿主代码或其他项目的数据。 */
public final class ContractTest {
    /** 新版添加核验项，原证据仍按旧版语义判定。 */
    public static void main(String[] args) {
        var target = Map.of("grade", "G8", "edition", "E2");
        var cases = List.of(target, Map.of("grade", "G8", "edition", "E2", "answers", "false"),
                Map.of("grade", "G8", "edition", "E2", "answers", "true"),
                Map.of("grade", "G8", "edition", "E2", "answers", "true", "proofread", "true"),
                Map.of("grade", "G8", "edition", "E1", "answers", "true"));
        for (int version : List.of(1, 2)) {
            var tool = new Education.GapTool(version).describe();
            if (tool.version() != version || !tool.modelVisibleFields().isEmpty() || tool.maxRows() != 10)
                throw new AssertionError("只读证据工具边界不符");
            var report = Education.report("education-demo.preparation", version, "zh-CN");
            if (report.sections().size() != 6 || !report.exports().contains("CSV")) throw new AssertionError("报告缺失必需指标或格式");
            for (var section : report.sections()) {
                var metric = Education.metric(section.metric(), section.version());
                if (version != metric.version() || !metric.dimensions().equals(List.of("grade", "edition"))
                        || !"core.coverage_line".equals(metric.fact()) || !"coverage.read".equals(metric.permission()))
                    throw new AssertionError("行业统计范围不一致");
            }
            RuleContract.quality(Education::quality, version, "education-demo.paper",
                    "education-demo.quality", "review_code", "EDU-0001", "invalid");
            RuleContract.check(Education::evaluate, version, "education-demo.paper", target, cases,
                    List.of(Verdict.REVIEW, Verdict.NO_MATCH, version == 1 ? Verdict.MATCH : Verdict.REVIEW,
                            Verdict.MATCH, Verdict.NO_MATCH));
        }
    }
}
