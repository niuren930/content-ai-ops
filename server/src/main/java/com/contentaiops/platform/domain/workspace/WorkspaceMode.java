package com.contentaiops.platform.domain.workspace;

import java.util.Set;

/** 工作空间模式仅规定初始组合，后续允许管理员按实际需要调整。 */
public enum WorkspaceMode {
    /** 只保留基础能力。 */
    SIMPLE,
    /** 开启团队的制作、分发和反馈流程。 */
    TEAM,
    /** 保留原有全部模块。 */
    ENTERPRISE;

    /** 初始化模式或恢复预设时使用，不影响成员原有身份。 */
    public Set<WorkspaceFeature> defaults() {
        return switch (this) {
            case SIMPLE -> Set.of();
            case TEAM -> Set.of(
                    WorkspaceFeature.PLANNING,
                    WorkspaceFeature.WORK_ORDERS,
                    WorkspaceFeature.DISTRIBUTION,
                    WorkspaceFeature.FEEDBACK);
            case ENTERPRISE -> Set.of(WorkspaceFeature.values());
        };
    }
}
