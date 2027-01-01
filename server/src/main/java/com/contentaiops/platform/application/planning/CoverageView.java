package com.contentaiops.platform.application.planning;

import com.contentaiops.platform.domain.planning.CoverageLine;
import com.contentaiops.platform.domain.planning.CoverageRun;
import com.contentaiops.platform.domain.planning.Gap;
import com.contentaiops.platform.domain.planning.PreparationPlan;
import java.util.List;

/** 当前计划配置、最近完整覆盖批次及其需求结果和持续缺口。 */
public record CoverageView(
        PreparationPlan plan,
        CoverageRun run,
        List<CoverageLine> lines,
        List<Gap> gaps,
        boolean stale,
        List<com.contentaiops.platform.domain.planning.DeadlineSnapshot> deadlines,
        /** 同一事务内依据本次批次与冻结台账计算的指标。 */
        com.contentaiops.platform.domain.planning.ReadinessMetrics metrics) {
    /** 规范化需求结果行与缺口列表，将空值转为不可变空集合。 */
    public CoverageView {
        lines = lines == null ? List.of() : List.copyOf(lines);
        deadlines = deadlines == null ? List.of() : List.copyOf(deadlines);
        gaps = gaps == null ? List.of() : List.copyOf(gaps);
    }
}
