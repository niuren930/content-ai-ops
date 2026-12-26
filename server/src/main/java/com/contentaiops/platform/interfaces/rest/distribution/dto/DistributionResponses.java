package com.contentaiops.platform.interfaces.rest.distribution.dto;

import com.contentaiops.platform.application.distribution.AvailableReleaseView;
import com.contentaiops.platform.application.distribution.ClaimView;
import com.contentaiops.platform.application.distribution.ReleaseDetail;
import com.contentaiops.platform.domain.distribution.ChannelReceipt;
import com.contentaiops.platform.domain.distribution.ClaimAccessEvent;
import com.contentaiops.platform.domain.distribution.ExternalCopyDisposition;
import com.contentaiops.platform.domain.distribution.ReleaseItem;
import com.contentaiops.platform.domain.distribution.ReleaseRevision;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** 发布、回执、领取和外部副本处置响应。 */
public final class DistributionResponses {
    private DistributionResponses() {}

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

    public record CatalogView(
            UUID releaseId,
            String status,
            String title,
            String audience,
            String channel,
            String timezone,
            OffsetDateTime openFrom,
            OffsetDateTime openUntil,
            List<ItemView> items) {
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
                    view.items().stream().map(ItemView::from).toList());
        }
    }

    public record ClaimEventView(UUID id, String eventType, UUID fileId, String detail, OffsetDateTime occurredAt) {
        public static ClaimEventView from(ClaimAccessEvent event) {
            return new ClaimEventView(
                    event.id(), event.eventType().name(), event.fileId(), event.detail(), event.occurredAt());
        }
    }

    public record ClaimFileView(UUID fileId, String originalName, long sizeBytes, String mimeType, String sha256) {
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
