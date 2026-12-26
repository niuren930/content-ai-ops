package com.contentaiops.platform.infrastructure.persistence.entity;

import java.util.UUID;

/** 业务导出查询投影。 */
public final class BusinessExportRows {
    /** 工具类禁止实例化。 */
    private BusinessExportRows() {}

    /** 工作空间核心对象数量行。 */
    public static class CountRow {
        public long members;
        public long assets;
        public long assetVersions;
        public long contentFiles;
        public long plans;
        public long releases;
        public long claims;
        public long feedbacks;
        public long auditEvents;
    }

    /** 文件摘要清单行。 */
    public static class FileRow {
        public UUID fileId;
        public String originalName;
        public long sizeBytes;
        public String mimeType;
        public String sha256;
        public String uploadStatus;
        public String securityStatus;
    }
}
