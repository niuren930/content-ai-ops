package com.contentaiops.platform.interfaces.rest.distribution.dto;

import com.contentaiops.platform.application.distribution.AvailableReleaseView;
import com.contentaiops.platform.application.distribution.ClaimApplicationService;
import com.contentaiops.platform.application.distribution.ClaimView;
import com.contentaiops.platform.application.distribution.ReleaseDetail;
import com.contentaiops.platform.domain.distribution.ChannelReceipt;
import com.contentaiops.platform.domain.distribution.ClaimAccessEvent;
import com.contentaiops.platform.domain.distribution.ExternalCopyDisposition;
import com.contentaiops.platform.domain.distribution.ReleaseItem;
import com.contentaiops.platform.domain.distribution.ReleaseRevision;
import com.contentaiops.platform.interfaces.rest.common.PageResponse;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 发布、回执、领取和外部副本处置响应。 */
public final class DistributionResponses {
    /** 私有构造器，禁止实例化该响应 DTO 容器类。 */
    private DistributionResponses() {}

    /**
     * 授权范围内的清单内容项领取统计。
     * @param releaseItemId 清单内容项标识
     * @param claimed 历史领取数
     * @param confirmed 已确认使用的领取数
     * @param invalidated 已失效的领取数
     */
    public record ClaimCount(UUID releaseItemId, long claimed, long confirmed, long invalidated) {}

    /**
     * 未领齐成员，只向兼具成员管理权的负责人提供。
     * @param userId 应领成员账号标识
     * @param displayName 当前展示名
     * @param missing 尚未领取的内容项数
     */
    public record MissingRecipient(UUID userId, String displayName, long missing) {}

    /**
     * 发布清单开放时应领成员的实际进度。
     * @param capturedAt 冻结时刻，无快照时为空
     * @param expected 应领人数，历史未知时为空
     * @param complete 全部领齐人数，历史未知时为空
     * @param confirmed 全部确认使用人数，历史未知时为空
     * @param missing 仅有权查看成员时返回待跟进分页
     */
    public record TargetProgress(
            OffsetDateTime capturedAt,
            Long expected,
            Long complete,
            Long confirmed,
            PageResponse<MissingRecipient> missing) {
        /** 无历史基线时不以零代替，避免误报全部完成。 */
        public static TargetProgress from(ClaimApplicationService.TargetProgress progress) {
            var counts = progress.counts();
            if (counts == null) return new TargetProgress(null, null, null, null, null);
            return new TargetProgress(
                    counts.capturedAt(),
                    counts.expected(),
                    counts.complete(),
                    counts.confirmed(),
                    progress.missing() == null
                            ? null
                            : PageResponse.from(
                                    progress.missing(),
                                    row -> new MissingRecipient(row.userId(), row.displayName(), row.missing())));
        }
    }

    public record RevisionView(
            UUID id,
            int revisionNo,
            String title,
            String purpose,
            String audience,
            String channel,
            String region,
            String timezone,
            OffsetDateTime useFrom,
            OffsetDateTime useUntil,
            OffsetDateTime openFrom,
            OffsetDateTime openUntil,
            String note) {
        /**
         * 由发布清单修订领域对象构建响应视图。
         *
         * @param revision 发布清单修订
         * @return 修订响应视图
         */
        public static RevisionView from(ReleaseRevision revision) {
            return new RevisionView(
                    revision.id(),
                    revision.revisionNo(),
                    revision.title(),
                    revision.purpose(),
                    revision.audience(),
                    revision.channel(),
                    revision.region(),
                    revision.timezone(),
                    revision.useFrom(),
                    revision.useUntil(),
                    revision.openFrom(),
                    revision.openUntil(),
                    revision.note());
        }
    }

    public record ItemView(UUID id, UUID assetId, UUID assetVersionId, String title, String typeCode) {
        /**
         * 由发布清单内容项领域对象构建响应视图。
         *
         * @param item 发布清单内容项
         * @return 内容项响应视图
         */
        public static ItemView from(ReleaseItem item) {
            return new ItemView(item.id(), item.assetId(), item.assetVersionId(), item.title(), item.typeCode());
        }
    }

    public record ReceiptView(
            UUID id,
            UUID releaseRevisionId,
            UUID releaseItemId,
            UUID assetVersionId,
            String targetIdentity,
            String entryUrl,
            String evidence,
            String status,
            UUID verifierId,
            OffsetDateTime verifiedAt,
            String note,
            OffsetDateTime createdAt) {
        /**
         * 由渠道回执领域对象构建响应视图，状态以枚举名称输出。
         *
         * @param receipt 渠道回执
         * @return 渠道回执响应视图
         */
        public static ReceiptView from(ChannelReceipt receipt) {
            return new ReceiptView(
                    receipt.id(),
                    receipt.releaseRevisionId(),
                    receipt.releaseItemId(),
                    receipt.assetVersionId(),
                    receipt.targetIdentity(),
                    receipt.entryUrl(),
                    receipt.evidence(),
                    receipt.status().name(),
                    receipt.verifierId(),
                    receipt.verifiedAt(),
                    receipt.note(),
                    receipt.createdAt());
        }
    }

    public record DispositionView(
            UUID id,
            UUID releaseId,
            UUID releaseItemId,
            UUID assetVersionId,
            String targetIdentity,
            String entryUrl,
            String status,
            String note,
            UUID resolvedBy,
            OffsetDateTime resolvedAt,
            long lockVersion) {
        /**
         * 由外部副本处置领域对象构建响应视图，状态以枚举名称输出。
         *
         * @param disposition 外部副本处置记录
         * @return 外部副本处置响应视图
         */
        public static DispositionView from(ExternalCopyDisposition disposition) {
            return new DispositionView(
                    disposition.id(),
                    disposition.releaseId(),
                    disposition.releaseItemId(),
                    disposition.assetVersionId(),
                    disposition.targetIdentity(),
                    disposition.entryUrl(),
                    disposition.status().name(),
                    disposition.note(),
                    disposition.resolvedBy(),
                    disposition.resolvedAt(),
                    disposition.lockVersion());
        }
    }

    public record ReleaseView(
            UUID id,
            UUID workspaceId,
            UUID planId,
            String status,
            int currentRevisionNo,
            long lockVersion,
            RevisionView revision,
            List<ItemView> items,
            List<ReceiptView> receipts,
            List<DispositionView> dispositions,
            List<String> openBlockers) {
        /**
         * 由发布清单详情聚合构建响应视图，映射当前修订、内容项、回执、处置记录及开放阻断原因。
         *
         * @param detail 发布清单详情
         * @return 发布清单响应视图
         */
        public static ReleaseView from(ReleaseDetail detail) {
            return new ReleaseView(
                    detail.release().id(),
                    detail.release().workspaceId(),
                    detail.release().planId(),
                    detail.release().status().name(),
                    detail.release().currentRevisionNo(),
                    detail.release().lockVersion(),
                    RevisionView.from(detail.revision()),
                    detail.items().stream().map(ItemView::from).toList(),
                    detail.receipts().stream().map(ReceiptView::from).toList(),
                    detail.dispositions().stream().map(DispositionView::from).toList(),
                    detail.openBlockers());
        }
    }

    /**
     * 受众可见的目录及当前用户自己的领取标记。
     * @param myClaims 本页内容项标识到本人最近领取标识的映射，未领取的项省略
     */
    public record CatalogView(
            UUID releaseId,
            String status,
            String title,
            String audience,
            String channel,
            String timezone,
            OffsetDateTime openFrom,
            OffsetDateTime openUntil,
            List<ItemView> items,
            Map<UUID, UUID> myClaims) {
        /**
         * 由内容使用者可见的开放清单视图构建目录响应，不包含回执和证据信息。
         *
         * @param view 开放清单视图
         * @return 开放清单目录响应视图
         */
        public static CatalogView from(AvailableReleaseView view) {
            return new CatalogView(
                    view.release().id(),
                    view.release().status().name(),
                    view.revision().title(),
                    view.revision().audience(),
                    view.revision().channel(),
                    view.revision().timezone(),
                    view.revision().openFrom(),
                    view.revision().openUntil(),
                    view.items().stream().map(ItemView::from).toList(),
                    view.myClaims());
        }
    }

    public record ClaimEventView(UUID id, String eventType, UUID fileId, String detail, OffsetDateTime occurredAt) {
        /**
         * 由领取访问事件领域对象构建响应视图，事件类型以枚举名称输出。
         *
         * @param event 领取访问事件
         * @return 领取访问事件响应视图
         */
        public static ClaimEventView from(ClaimAccessEvent event) {
            return new ClaimEventView(
                    event.id(), event.eventType().name(), event.fileId(), event.detail(), event.occurredAt());
        }
    }

    public record ClaimFileView(UUID fileId, String originalName, long sizeBytes, String mimeType, String sha256) {
        /**
         * 由内容文件领域对象构建领取文件响应视图。
         *
         * @param file 内容文件
         * @return 领取文件响应视图
         */
        public static ClaimFileView from(com.contentaiops.platform.domain.file.ContentFile file) {
            return new ClaimFileView(file.id(), file.originalName(), file.sizeBytes(), file.mimeType(), file.sha256());
        }
    }

    public record ClaimView(
            UUID id,
            UUID releaseId,
            UUID releaseRevisionId,
            UUID releaseItemId,
            UUID assetId,
            UUID assetVersionId,
            String audience,
            UUID consumerId,
            String status,
            OffsetDateTime claimedAt,
            OffsetDateTime invalidatedAt,
            String invalidationReason,
            long lockVersion,
            String releaseStatus,
            String title,
            OffsetDateTime openFrom,
            OffsetDateTime openUntil,
            boolean downloadable,
            String blockedReason,
            List<ClaimFileView> files,
            List<ClaimEventView> events) {
        /**
         * 由应用层领取详情视图构建响应视图，汇总领取状态、清单状态、阻断原因、文件列表及访问事件。
         *
         * @param view 应用层领取详情视图
         * @return 领取详情响应视图
         */
        public static ClaimView from(com.contentaiops.platform.application.distribution.ClaimView view) {
            com.contentaiops.platform.domain.distribution.Claim claim = view.claim();
            return new ClaimView(
                    claim.id(),
                    claim.releaseId(),
                    claim.releaseRevisionId(),
                    claim.releaseItemId(),
                    view.item().assetId(),
                    claim.assetVersionId(),
                    claim.audience(),
                    claim.consumerId(),
                    claim.status().name(),
                    claim.claimedAt(),
                    claim.invalidatedAt(),
                    claim.invalidationReason(),
                    claim.lockVersion(),
                    view.release().status().name(),
                    view.revision().title(),
                    view.revision().openFrom(),
                    view.revision().openUntil(),
                    view.downloadable(),
                    view.blockedReason(),
                    view.files().stream().map(ClaimFileView::from).toList(),
                    view.events().stream().map(ClaimEventView::from).toList());
        }
    }
}
