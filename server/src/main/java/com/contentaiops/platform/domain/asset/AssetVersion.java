package com.contentaiops.platform.domain.asset;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 不可变内容快照与受控状态，锁版本与业务版本号相互独立。 */
public record AssetVersion(
        UUID id,
        UUID workspaceId,
        UUID assetId,
        int number,
        UUID previousVersionId,
        UUID requestKey,
        VersionContent content,
        UUID createdBy,
        OffsetDateTime createdAt,
        VersionStatus status,
        LicenseStatus licenseStatus,
        UUID reviewerId,
        String reviewComment,
        PublicationScope publication,
        long lockVersion) {

    public static AssetVersion create(
            UUID workspaceId,
            UUID assetId,
            int number,
            UUID previousVersionId,
            UUID requestKey,
            VersionContent content,
            UUID actorId,
            OffsetDateTime now) {
        return new AssetVersion(
                UUID.randomUUID(),
                workspaceId,
                assetId,
                number,
                previousVersionId,
                requestKey,
                content,
                actorId,
                now,
                VersionStatus.DRAFT,
                LicenseStatus.UNKNOWN,
                null,
                null,
                null,
                0L);
    }

    /** 将通过独立制作审核和许可复核的稿件一次性登记为正式资产版本。 */
    public static AssetVersion publishedFromWorkOrder(
            UUID workspaceId,
            UUID assetId,
            int number,
            UUID previousVersionId,
            UUID requestKey,
            VersionContent content,
            UUID makerId,
            UUID reviewerId,
            String reviewComment,
            PublicationScope publication,
            OffsetDateTime now) {
        if (reviewerId == null || reviewerId.equals(makerId)) {
            throw new AssetStateException("制作单审核人不能是稿件制作人");
        }
        if (publication == null) throw new AssetStateException("制作单发布范围不能为空");
        return new AssetVersion(
                UUID.randomUUID(),
                workspaceId,
                assetId,
                number,
                previousVersionId,
                requestKey,
                content,
                makerId,
                now,
                VersionStatus.PUBLISHED,
                LicenseStatus.VERIFIED,
                reviewerId,
                reviewComment,
                publication,
                0L);
    }

    public AssetVersion submit(UUID reviewer) {
        requireStatus(VersionStatus.DRAFT);
        if (reviewer == null) throw new AssetStateException("审核人不能为空");
        if (createdBy.equals(reviewer)) throw new AssetStateException("制作人不能审核自己的稿件");
        return next(VersionStatus.IN_REVIEW, licenseStatus, reviewer, null, publication);
    }

    public AssetVersion review(UUID actorId, boolean approved, String comment, java.util.Map<String, Boolean> checks) {
        requireStatus(VersionStatus.IN_REVIEW);
        if (!actorId.equals(reviewerId) || actorId.equals(createdBy))
            throw new AssetStateException("只有受派且非制作人本人的审核人可以审核");
        if (!approved && (comment == null || comment.isBlank())) throw new AssetStateException("退回必须填写原因");
        if (checks == null
                || !checks.keySet().equals(java.util.Set.copyOf(content.acceptanceItems()))
                || checks.values().stream().anyMatch(java.util.Objects::isNull)
                || (approved && checks.values().stream().anyMatch(value -> !value))) {
            throw new AssetStateException("必须逐项审核，所有必需项通过后才能批准");
        }
        return next(
                approved ? VersionStatus.APPROVED : VersionStatus.CHANGES_REQUESTED,
                licenseStatus,
                reviewerId,
                comment == null ? "" : comment.trim(),
                publication);
    }

    public AssetVersion verifyLicense(LicenseStatus decision) {
        if (status == VersionStatus.WITHDRAWN
                || licenseStatus == LicenseStatus.REVOKED
                || decision == null
                || decision == LicenseStatus.UNKNOWN) {
            throw new AssetStateException("已撤回或已撤销许可的版本不能重新放行，请创建新版本");
        }
        if (status == VersionStatus.PUBLISHED && decision != LicenseStatus.REVOKED) {
            throw new AssetStateException("已发布版本的许可只能撤销；变更许可声明请创建新版本");
        }
        if (decision == LicenseStatus.VERIFIED) content.sourceLicense().requireEvidence();
        return next(status, decision, reviewerId, reviewComment, publication);
    }

    public AssetVersion publish(PublicationScope scope, OffsetDateTime now) {
        requireStatus(VersionStatus.APPROVED);
        if (licenseStatus != LicenseStatus.VERIFIED || !content.sourceLicense().covers(scope)) {
            throw new AssetStateException("许可尚未核验或未覆盖完整用途、受众、渠道、地域和使用时间");
        }
        if (!scope.until().isAfter(now)) throw new AssetStateException("使用窗口已经结束，不能发布");
        return next(VersionStatus.PUBLISHED, licenseStatus, reviewerId, reviewComment, scope);
    }

    public AssetVersion withdraw() {
        requireStatus(VersionStatus.PUBLISHED);
        return next(VersionStatus.WITHDRAWN, licenseStatus, reviewerId, reviewComment, publication);
    }

    private AssetVersion next(
            VersionStatus nextStatus, LicenseStatus license, UUID reviewer, String comment, PublicationScope scope) {
        return new AssetVersion(
                id,
                workspaceId,
                assetId,
                number,
                previousVersionId,
                requestKey,
                content,
                createdBy,
                createdAt,
                nextStatus,
                license,
                reviewer,
                comment,
                scope,
                lockVersion + 1);
    }

    private void requireStatus(VersionStatus expected) {
        if (status != expected) throw new AssetStateException("当前版本状态不允许此操作：" + status);
    }
}
