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

    /** 创建草稿内容版本，初始许可状态为未核验、锁版本为 0，尚无审核信息与发布范围。 */
    public static AssetVersion create(
            UUID workspaceId,
            UUID assetId,
            int number,
            UUID previousVersionId,
            UUID requestKey,
            VersionContent content,
            UUID actorId,
            OffsetDateTime now) {
        // 新版本从草稿、未核验许可和零锁版本开始，待后续流转补充审核与发布信息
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
        // 审核人不得为空且不能与制作人相同，保证审核职责分离
        if (reviewerId == null || reviewerId.equals(makerId)) {
            throw new AssetStateException("制作单审核人不能是稿件制作人");
        }
        // 制作单发布范围必填，用于确认许可覆盖范围
        if (publication == null) throw new AssetStateException("制作单发布范围不能为空");
        // 一次性登记为已发布且许可已核验，同时固定审核人、审核意见与发布范围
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

    /**
     * 将草稿版本提交给审核人，进入审核中状态并清空审核意见。
     *
     * @throws AssetStateException 当前状态不是草稿、审核人为空或审核人为制作人本人
     */
    public AssetVersion submit(UUID reviewer) {
        requireStatus(VersionStatus.DRAFT);
        // 审核人必填且不能是制作人本人，保证制作与审核分离
        if (reviewer == null) throw new AssetStateException("审核人不能为空");
        if (createdBy.equals(reviewer)) throw new AssetStateException("制作人不能审核自己的稿件");
        // 记录受派审核人并转入审核中
        return next(VersionStatus.IN_REVIEW, licenseStatus, reviewer, null, publication);
    }

    /**
     * 审核人按验收项逐项给出检查结果并决定通过或退回。
     * 仅受派且非制作人本人的审核人可操作；退回必须填写原因，批准要求所有验收项均通过。
     *
     * @throws AssetStateException 当前状态不是审核中、审核人非受派审核人或为制作人本人、
     *         退回未填写原因或验收项检查不完整
     */
    public AssetVersion review(UUID actorId, boolean approved, String comment, java.util.Map<String, Boolean> checks) {
        requireStatus(VersionStatus.IN_REVIEW);
        // 审核必须由受派审核人本人执行，且制作人不能审核自己的稿件
        if (!actorId.equals(reviewerId) || actorId.equals(createdBy))
            throw new AssetStateException("只有受派且非制作人本人的审核人可以审核");
        // 退回修改必须说明原因
        if (!approved && (comment == null || comment.isBlank())) throw new AssetStateException("退回必须填写原因");
        // 检查项必须覆盖全部验收项且无空值；批准时所有验收项都必须通过
        if (checks == null
                || !checks.keySet().equals(java.util.Set.copyOf(content.acceptanceItems()))
                || checks.values().stream().anyMatch(java.util.Objects::isNull)
                || (approved && checks.values().stream().anyMatch(value -> !value))) {
            throw new AssetStateException("必须逐项审核，所有必需项通过后才能批准");
        }
        // 根据审核结论流转为已通过或审核退回，并记录审核意见
        return next(
                approved ? VersionStatus.APPROVED : VersionStatus.CHANGES_REQUESTED,
                licenseStatus,
                reviewerId,
                comment == null ? "" : comment.trim(),
                publication);
    }

    /**
     * 登记许可核验结论，保持当前版本流转状态与审核信息不变。
     * 已撤回版本和许可已撤销版本不能重新核验，结论不能为空或未知；已发布版本只允许撤销许可；
     * 核验通过前必须补全来源许可证据。
     *
     * @throws AssetStateException 版本已撤回、许可已撤销、结论为空或未知、已发布版本尝试非撤销结论，
     *         或核验通过时许可证据不完整
     */
    public AssetVersion verifyLicense(LicenseStatus decision) {
        // 已撤回或许可已撤销的版本不可重新放行，也不接受空或未知结论
        if (status == VersionStatus.WITHDRAWN
                || licenseStatus == LicenseStatus.REVOKED
                || decision == null
                || decision == LicenseStatus.UNKNOWN) {
            throw new AssetStateException("已撤回或已撤销许可的版本不能重新放行，请创建新版本");
        }
        // 已发布版本的许可只能撤销，变更许可声明须创建新版本
        if (status == VersionStatus.PUBLISHED && decision != LicenseStatus.REVOKED) {
            throw new AssetStateException("已发布版本的许可只能撤销；变更许可声明请创建新版本");
        }
        // 核验通过前强制校验来源、作者、证据、允许范围和有效期等要素完整
        if (decision == LicenseStatus.VERIFIED) content.sourceLicense().requireEvidence();
        // 仅更新许可结论并递增锁版本，版本状态与审核信息保持不变
        return next(status, decision, reviewerId, reviewComment, publication);
    }

    /** 允许整理的用途必须单独声明并经过许可核验，不能由普通发布用途推导。 */
    public boolean allowsMetadata(UUID fileId, OffsetDateTime now) {
        return status != VersionStatus.WITHDRAWN
                && licenseStatus == LicenseStatus.VERIFIED
                && content.fileIds().contains(fileId)
                && content.sourceLicense().validAt(now)
                && content.sourceLicense().purposes().contains("AI_METADATA");
    }

    /** 仅核验通过且完整覆盖目标用途和使用时段的许可可用于发布或分发。 */
    public boolean hasVerifiedLicenseFor(PublicationScope scope) {
        return licenseStatus == LicenseStatus.VERIFIED
                && content.sourceLicense().covers(scope);
    }

    /**
     * 将审核通过且许可已核验的版本按指定发布范围发布，要求许可覆盖完整范围且使用窗口尚未结束。
     *
     * @throws AssetStateException 当前状态不是审核通过、许可未核验或未覆盖发布范围、使用窗口已结束
     */
    public AssetVersion publish(PublicationScope scope, OffsetDateTime now) {
        requireStatus(VersionStatus.APPROVED);
        // 许可必须已验证并完整覆盖用途、受众、渠道、地域与使用时间窗口
        if (!hasVerifiedLicenseFor(scope)) {
            throw new AssetStateException("许可尚未核验或未覆盖完整用途、受众、渠道、地域和使用时间");
        }
        // 截止时间不晚于当前时刻说明使用窗口已经结束，禁止发布
        if (!scope.until().isAfter(now)) throw new AssetStateException("使用窗口已经结束，不能发布");
        // 写入发布范围并置为已发布
        return next(VersionStatus.PUBLISHED, licenseStatus, reviewerId, reviewComment, scope);
    }

    /**
     * 撤回已发布版本，撤回后不可重新发布。
     *
     * @throws AssetStateException 当前状态不是已发布
     */
    public AssetVersion withdraw() {
        requireStatus(VersionStatus.PUBLISHED);
        // 仅切换为已撤回，保留原审核信息与发布范围
        return next(VersionStatus.WITHDRAWN, licenseStatus, reviewerId, reviewComment, publication);
    }

    /**
     * 复制当前版本并应用新的状态、许可结论、审核信息与发布范围，其他不可变字段保持原值，
     * 同时将锁版本加一。
     */
    private AssetVersion next(
            VersionStatus nextStatus, LicenseStatus license, UUID reviewer, String comment, PublicationScope scope) {
        // 不可变复制：沿用原版本标识、业务版本号、内容快照与创建信息，仅替换流转字段并递增锁版本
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

    /** 校验当前状态等于期望状态，否则抛出携带当前状态的版本状态异常。 */
    private void requireStatus(VersionStatus expected) {
        if (status != expected) throw new AssetStateException("当前版本状态不允许此操作：" + status);
    }
}
