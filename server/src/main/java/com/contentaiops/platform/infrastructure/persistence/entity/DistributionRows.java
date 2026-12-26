package com.contentaiops.platform.infrastructure.persistence.entity;

import java.time.OffsetDateTime;
import java.util.UUID;

/** D4 发布、回执、领取与外部副本持久化行集合。 */
public final class DistributionRows {
    /** 工具类禁止实例化。 */
    private DistributionRows() {}

    /** 发布清单主表行。 */
    public static class ReleaseRow {
        public UUID id;
        public UUID workspaceId;
        public UUID planId;
        public String status;
        public int currentRevisionNo;
        public UUID requestKey;
        public UUID createdBy;
        public OffsetDateTime createdAt;
        public UUID updatedBy;
        public OffsetDateTime updatedAt;
        public long lockVersion;
    }

    /** 不可变发布清单修订行。 */
    public static class ReleaseRevisionRow {
        public UUID id;
        public UUID workspaceId;
        public UUID releaseId;
        public int revisionNo;
        public String title;
        public String purpose;
        public String audience;
        public String channel;
        public String region;
        public String timezone;
        public OffsetDateTime useFrom;
        public OffsetDateTime useUntil;
        public OffsetDateTime openFrom;
        public OffsetDateTime openUntil;
        public String note;
        public UUID createdBy;
        public OffsetDateTime createdAt;
    }

    /** 清单锁定版本内容项行。 */
    public static class ReleaseItemRow {
        public UUID id;
        public UUID workspaceId;
        public UUID releaseRevisionId;
        public UUID assetId;
        public UUID assetVersionId;
        public String title;
        public String typeCode;
        public OffsetDateTime createdAt;
    }

    /** 人工渠道回执行。 */
    public static class ChannelReceiptRow {
        public UUID id;
        public UUID workspaceId;
        public UUID releaseId;
        public UUID releaseRevisionId;
        public UUID releaseItemId;
        public UUID assetVersionId;
        public String targetIdentity;
        public String entryUrl;
        public String evidence;
        public String status;
        public UUID verifierId;
        public OffsetDateTime verifiedAt;
        public String note;
        public UUID requestKey;
        public OffsetDateTime createdAt;
    }

    /** 受控领取记录行。 */
    public static class ClaimRow {
        public UUID id;
        public UUID workspaceId;
        public UUID releaseId;
        public UUID releaseRevisionId;
        public UUID releaseItemId;
        public UUID assetVersionId;
        public String audience;
        public UUID consumerId;
        public String status;
        public UUID requestKey;
        public OffsetDateTime claimedAt;
        public OffsetDateTime invalidatedAt;
        public String invalidationReason;
        public long lockVersion;
    }

    /** 领取访问证据行。 */
    public static class ClaimAccessEventRow {
        public UUID id;
        public UUID workspaceId;
        public UUID claimId;
        public UUID actorId;
        public String eventType;
        public UUID fileId;
        public String detail;
        public OffsetDateTime occurredAt;
    }

    /** 外部副本处置行。 */
    public static class ExternalCopyDispositionRow {
        public UUID id;
        public UUID workspaceId;
        public UUID releaseId;
        public UUID releaseItemId;
        public UUID assetVersionId;
        public String targetIdentity;
        public String entryUrl;
        public String status;
        public String note;
        public UUID recordedBy;
        public OffsetDateTime recordedAt;
        public UUID resolvedBy;
        public OffsetDateTime resolvedAt;
        public long lockVersion;
    }
}
