package example.sales;

import com.contentaiops.sdk.CoverageRuleProvider.Verdict;
import com.contentaiops.testkit.RuleContract;
import java.util.*;

/** 固定合成样例，不读取宿主代码或其他项目的数据。 */
public final class ContractTest {
    /** 新版添加核验项，原证据仍按旧版语义判定。 */
    public static void main(String[] args) {
        var target = Map.of("product", "P1", "region", "EAST");
        var cases = List.of(target, Map.of("product", "P1", "region", "EAST", "approved", "false"),
                Map.of("product", "P1", "region", "EAST", "approved", "true"),
                Map.of("product", "P1", "region", "EAST", "approved", "true", "verified", "true"),
                Map.of("product", "P1", "region", "WEST", "approved", "true"));
        for (int version : List.of(1, 2)) {
            var tool = new Sales.GapTool(version).describe();
            if (tool.version() != version || !tool.modelVisibleFields().isEmpty() || tool.maxRows() != 10)
                throw new AssertionError("只读证据工具边界不符");
            var report = Sales.report("sales-demo.preparation", version, "zh-CN");
            if (report.sections().size() != 6 || !report.exports().contains("CSV")) throw new AssertionError("报告缺失必需指标或格式");
            for (var section : report.sections()) {
                var metric = Sales.metric(section.metric(), section.version());
                if (version != metric.version() || !metric.dimensions().equals(List.of("product", "region"))
                        || !"core.coverage_line".equals(metric.fact()) || !"coverage.read".equals(metric.permission()))
                    throw new AssertionError("行业统计范围不一致");
            }
            RuleContract.quality(Sales::quality, version, "sales-demo.brochure",
                    "sales-demo.quality", "review_code", "SALE-0001", "invalid");
            RuleContract.check(Sales::evaluate, version, "sales-demo.brochure", target, cases,
                    List.of(Verdict.REVIEW, Verdict.NO_MATCH, version == 1 ? Verdict.MATCH : Verdict.REVIEW,
                            Verdict.MATCH, Verdict.NO_MATCH));
        }
    }
}
