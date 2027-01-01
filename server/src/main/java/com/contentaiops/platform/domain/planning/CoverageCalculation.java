package com.contentaiops.platform.domain.planning;

import java.util.List;

/** 覆盖算法输出，不包含持久化标识。 */
public record CoverageCalculation(
        List<CoverageLine> lines,
        CoverageSummary summary,
        /** 仅新覆盖批次保存行业结果，清单资格校验不生成报告。 */
        List<IndustrySnapshot> industry) {
    /** 普通批次不创建附加数据。 */
    public CoverageCalculation(List<CoverageLine> lines, CoverageSummary summary) {
        this(lines, summary, List.of());
    }
    /** 保持计算完成时的结果。 */
    public CoverageCalculation {
        lines = List.copyOf(lines);
        industry = List.copyOf(industry);
    }
}
