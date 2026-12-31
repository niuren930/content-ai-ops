package com.contentaiops.platform.domain.workspace;

import java.time.OffsetDateTime;
import java.util.Set;
import java.util.UUID;

/**
 * 工作空间领域对象。
 *
 * @param id 工作空间 ID
 * @param name 工作空间名称
 * @param timezone IANA 时区名称
 * @param createdAt 创建时间
 * @param mode 创建或最近一次选择的模式
 * @param enabledFeatures 空间实际开启的可选模块
 * @param templateCode 创建时的行业场景，仅用于引导
 * @param lockVersion 空间配置并发版本
 */
public record Workspace(
        UUID id,
        String name,
        String timezone,
        OffsetDateTime createdAt,
        WorkspaceMode mode,
        Set<WorkspaceFeature> enabledFeatures,
        long lockVersion,
        String templateCode) {
    /** 通用空间无需关联行业模板。 */
    public Workspace(
            UUID id,
            String name,
            String timezone,
            OffsetDateTime createdAt,
            WorkspaceMode mode,
            Set<WorkspaceFeature> enabledFeatures,
            long lockVersion) {
        this(id, name, timezone, createdAt, mode, enabledFeatures, lockVersion, null);
    }
    /** 固定读取时的功能快照。 */
    public Workspace {
        enabledFeatures = Set.copyOf(enabledFeatures);
    }

    /** 兼容既有空间，保留全部模块。 */
    public Workspace(UUID id, String name, String timezone, OffsetDateTime createdAt) {
        this(id, name, timezone, createdAt, WorkspaceMode.ENTERPRISE, WorkspaceMode.ENTERPRISE.defaults(), 0L);
    }
}
