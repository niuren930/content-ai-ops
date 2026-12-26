package com.contentaiops.platform.application.port.out.planning;

import com.contentaiops.platform.domain.planning.CoverageCandidate;
import java.util.List;
import java.util.UUID;

/** 提供当前空间内每个资产可供覆盖计算的版本投影。 */
public interface PlanningCandidateRepository {
    /** 查询工作空间内全部资产的可覆盖版本候选投影。 */
    List<CoverageCandidate> list(UUID workspaceId);
}
