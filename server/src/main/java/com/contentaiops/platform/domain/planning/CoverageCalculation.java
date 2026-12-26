package com.contentaiops.platform.domain.planning;

import java.util.List;

/** 覆盖算法输出，不包含持久化标识。 */
public record CoverageCalculation(List<CoverageLine> lines, CoverageSummary summary) {}
