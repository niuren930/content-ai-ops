package com.contentaiops.platform.application.port.out.distribution;

import com.contentaiops.platform.domain.distribution.ChannelReceipt;
import com.contentaiops.platform.domain.distribution.Claim;
import com.contentaiops.platform.domain.distribution.ClaimAccessEvent;
import com.contentaiops.platform.domain.distribution.ExternalCopyDisposition;
import com.contentaiops.platform.domain.distribution.Release;
import com.contentaiops.platform.domain.distribution.ReleaseItem;
import com.contentaiops.platform.domain.distribution.ReleaseRevision;
import com.contentaiops.platform.domain.distribution.ReleaseStatus;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 发布清单、渠道回执、受控领取和外部副本处置的持久化端口。 */
public interface DistributionRepository {
    Optional<Release> findRelease(UUID workspaceId, UUID releaseId);

    /** 锁定发布清单行，串行化领取写入与撤回/关闭等状态变更。 */
    void lockRelease(UUID workspaceId, UUID releaseId);

    Optional<Release> findReleaseByRequest(UUID workspaceId, UUID actorId, UUID requestKey);

    List<Release> listReleases(UUID workspaceId, ReleaseStatus status, long offset, int limit);

    List<Release> listAvailableReleases(UUID workspaceId, String audience, OffsetDateTime now, long offset, int limit);

    List<Release> listReleasesByPlan(UUID workspaceId, UUID planId);

    List<Release> listReleasesContainingVersion(UUID workspaceId, UUID versionId);

    void createRelease(Release release);

    Release updateRelease(Release release);

    Optional<ReleaseRevision> findRevision(UUID workspaceId, UUID releaseId, int revisionNo);

    void createRevision(ReleaseRevision revision);

    void createItems(List<ReleaseItem> items);

    Optional<ReleaseItem> findItem(UUID workspaceId, UUID releaseRevisionId, UUID releaseItemId);

    List<ReleaseItem> listItems(UUID workspaceId, UUID releaseRevisionId);

    Optional<ChannelReceipt> findReceiptByRequest(UUID workspaceId, UUID verifierId, UUID requestKey);

    void createReceipt(ChannelReceipt receipt);

    List<ChannelReceipt> listReceipts(UUID workspaceId, UUID releaseId, UUID releaseRevisionId);

    Optional<Claim> findClaim(UUID workspaceId, UUID claimId);

    Optional<Claim> findClaimByRequest(UUID workspaceId, UUID consumerId, UUID requestKey);

    List<Claim> listClaims(UUID workspaceId, UUID consumerId, UUID releaseId, long offset, int limit);

    void createClaim(Claim claim);

    Claim updateClaim(Claim claim);

    void invalidateClaims(UUID workspaceId, UUID releaseId, String reason, OffsetDateTime now);

    void appendClaimEvent(ClaimAccessEvent event);

    List<ClaimAccessEvent> listClaimEvents(UUID workspaceId, UUID claimId, long offset, int limit);

    Optional<ExternalCopyDisposition> findDisposition(UUID workspaceId, UUID dispositionId);

    void createDisposition(ExternalCopyDisposition disposition);

    List<ExternalCopyDisposition> listDispositions(UUID workspaceId, UUID releaseId, long offset, int limit);

    ExternalCopyDisposition updateDisposition(ExternalCopyDisposition disposition);
}
