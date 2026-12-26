package com.contentaiops.platform.infrastructure.persistence.entity;

import java.time.OffsetDateTime;
import java.util.UUID;

/** D4 反馈、行动与时间线持久化行集合。 */
public final class FeedbackRows {
    /** 工具类禁止实例化。 */
    private FeedbackRows() {}

    /** 反馈主表行。 */
    public static class FeedbackRow {
        public UUID id;
        public UUID workspaceId;
        public UUID assetId;
        public UUID assetVersionId;
        public UUID releaseId;
        public UUID claimId;
        public String scenario;
        public String content;
        public UUID reporterId;
        public String status;
        public String resolution;
        public UUID requestKey;
        public OffsetDateTime createdAt;
        public UUID updatedBy;
        public OffsetDateTime updatedAt;
        public OffsetDateTime closedAt;
        public long lockVersion;
    }

    /** 反馈后续行动行。 */
    public static class FeedbackActionRow {
        public UUID id;
        public UUID workspaceId;
        public UUID feedbackId;
        public String actionType;
        public String summary;
        public UUID targetAssetId;
        public UUID planId;
        public UUID requirementId;
        public UUID createdBy;
        public OffsetDateTime createdAt;
    }

    /** 反馈时间线事件行。 */
    public static class FeedbackEventRow {
        public UUID id;
        public UUID workspaceId;
        public UUID feedbackId;
        public UUID actorId;
        public String eventType;
        public String detail;
        public OffsetDateTime createdAt;
    }
}
