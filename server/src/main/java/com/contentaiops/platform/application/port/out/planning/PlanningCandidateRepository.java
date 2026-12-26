package com.contentaiops.platform.application.port.out.planning;

import com.contentaiops.platform.domain.planning.CoverageCandidate;
import java.util.List;
import java.util.UUID;

/** 提供当前空间内每个资产可供覆盖计算的版本投影。 */
public interface PlanningCandidateRepository {
    List<CoverageCandidate> list(UUID workspaceId);
}
