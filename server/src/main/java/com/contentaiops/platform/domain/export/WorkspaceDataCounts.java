package com.contentaiops.platform.domain.export;

/** 工作空间导出可核对的数据数量。 */
public record WorkspaceDataCounts(
        long members,
        long assets,
        long assetVersions,
        long contentFiles,
        long plans,
        long releases,
        long claims,
        long feedbacks,
        long auditEvents) {}
