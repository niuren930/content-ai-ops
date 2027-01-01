package com.contentaiops.platform.infrastructure.persistence.repository;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.port.out.distribution.DistributionRepository;
import com.contentaiops.platform.domain.distribution.ChannelReceipt;
import com.contentaiops.platform.domain.distribution.Claim;
import com.contentaiops.platform.domain.distribution.ClaimAccessEvent;
import com.contentaiops.platform.domain.distribution.ClaimEventType;
import com.contentaiops.platform.domain.distribution.ClaimStatus;
import com.contentaiops.platform.domain.distribution.ExternalCopyDisposition;
import com.contentaiops.platform.domain.distribution.ExternalCopyStatus;
import com.contentaiops.platform.domain.distribution.ReceiptStatus;
import com.contentaiops.platform.domain.distribution.Release;
import com.contentaiops.platform.domain.distribution.ReleaseItem;
import com.contentaiops.platform.domain.distribution.ReleaseRevision;
import com.contentaiops.platform.domain.distribution.ReleaseStatus;
import com.contentaiops.platform.infrastructure.mapper.DistributionMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.DistributionRows;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

/** D4 发布、回执、领取和外部副本处置持久化适配器。 */
@Repository
public class DistributionRepositoryImpl implements DistributionRepository {
    private final DistributionMapper mapper;

    /** 创建发布分发仓储并注入 Mapper。 */
    public DistributionRepositoryImpl(DistributionMapper mapper) {
        this.mapper = mapper;
    }

    /** 按工作空间与发布清单 ID 查询发布清单。 */
    @Override
    public Optional<Release> findRelease(UUID workspaceId, UUID releaseId) {
        return Optional.ofNullable(mapper.findRelease(workspaceId, releaseId)).map(this::release);
    }

    /** 锁定发布清单行，不存在时抛出未找到异常。 */
    @Override
    public void lockRelease(UUID workspaceId, UUID releaseId) {
        if (mapper.lockRelease(workspaceId, releaseId) == null) {
            throw new ApplicationExceptions.NotFound("发布清单不存在");
        }
    }

    /** 按工作空间、创建人与幂等请求键查询发布清单。 */
    @Override
    public Optional<Release> findReleaseByRequest(UUID workspaceId, UUID actorId, UUID requestKey) {
        return Optional.ofNullable(mapper.findReleaseByRequest(workspaceId, actorId, requestKey))
                .map(this::release);
    }

    /** 按可选状态分页查询发布清单。 */
    @Override
    public List<Release> listReleases(UUID workspaceId, ReleaseStatus status, long offset, int limit) {
        return mapper.listReleases(workspaceId, status == null ? null : status.name(), offset, limit).stream()
                .map(this::release)
                .toList();
    }

    /** 分页查询受众在指定时间可用的 OPEN 发布清单。 */
    @Override
    public List<Release> listAvailableReleases(
            UUID workspaceId, String audience, OffsetDateTime now, long offset, int limit) {
        return mapper.listAvailableReleases(workspaceId, audience, now, offset, limit).stream()
                .map(this::release)
                .toList();
    }

    /** 查询计划下全部未作废的发布清单。 */
    @Override
    public List<Release> listReleasesByPlan(UUID workspaceId, UUID planId) {
        return mapper.listReleasesByPlan(workspaceId, planId).stream()
                .map(this::release)
                .toList();
    }

    /** 查询包含指定资产版本的未作废发布清单。 */
    @Override
    public List<Release> listReleasesContainingVersion(UUID workspaceId, UUID versionId) {
        return mapper.listReleasesContainingVersion(workspaceId, versionId).stream()
                .map(this::release)
                .toList();
    }

    /** 写入新的发布清单。 */
    @Override
    public void createRelease(Release release) {
        mapper.insertRelease(releaseRow(release));
    }

    /** 以乐观锁更新发布清单，影响行数不为 1 时抛出并发冲突异常。 */
    @Override
    public Release updateRelease(Release release) {
        // 乐观锁不匹配或记录不存在时抛出并发冲突
        if (mapper.updateRelease(releaseRow(release)) != 1) {
            throw new ApplicationExceptions.Conflict("发布清单已被其他请求修改，请刷新后重试");
        }
        return release;
    }

    /** 按发布清单与修订号查询发布修订。 */
    @Override
    public Optional<ReleaseRevision> findRevision(UUID workspaceId, UUID releaseId, int revisionNo) {
        return Optional.ofNullable(mapper.findRevision(workspaceId, releaseId, revisionNo))
                .map(this::revision);
    }

    /** 写入新的发布清单修订。 */
    @Override
    public void createRevision(ReleaseRevision revision) {
        mapper.insertRevision(revisionRow(revision));
    }

    /** 批量写入发布清单修订的内容项。 */
    @Override
    public void createItems(List<ReleaseItem> items) {
        // 逐项写入清单内容项
        for (ReleaseItem item : items) {
            mapper.insertItem(itemRow(item));
        }
    }

    /** 按发布修订与内容项 ID 查询清单项。 */
    @Override
    public Optional<ReleaseItem> findItem(UUID workspaceId, UUID releaseRevisionId, UUID releaseItemId) {
        return Optional.ofNullable(mapper.findItem(workspaceId, releaseRevisionId, releaseItemId))
                .map(this::item);
    }

    /** 按创建顺序查询发布修订的全部内容项。 */
    @Override
    public List<ReleaseItem> listItems(UUID workspaceId, UUID releaseRevisionId) {
        return mapper.listItems(workspaceId, releaseRevisionId).stream()
                .map(this::item)
                .toList();
    }

    /** 按核验人与幂等请求键查询渠道回执。 */
    @Override
    public Optional<ChannelReceipt> findReceiptByRequest(UUID workspaceId, UUID verifierId, UUID requestKey) {
        return Optional.ofNullable(mapper.findReceiptByRequest(workspaceId, verifierId, requestKey))
                .map(this::receipt);
    }

    /** 写入渠道回执。 */
    @Override
    public void createReceipt(ChannelReceipt receipt) {
        mapper.insertReceipt(receiptRow(receipt));
    }

    /** 查询发布修订的渠道回执，按创建时间倒序排列。 */
    @Override
    public List<ChannelReceipt> listReceipts(UUID workspaceId, UUID releaseId, UUID releaseRevisionId) {
        return mapper.listReceipts(workspaceId, releaseId, releaseRevisionId).stream()
                .map(this::receipt)
                .toList();
    }

    /** 按工作空间与领取记录 ID 查询领取记录。 */
    @Override
    public Optional<Claim> findClaim(UUID workspaceId, UUID claimId) {
        return Optional.ofNullable(mapper.findClaim(workspaceId, claimId)).map(this::claim);
    }

    /** 按领取人与幂等请求键查询领取记录。 */
    @Override
    public Optional<Claim> findClaimByRequest(UUID workspaceId, UUID consumerId, UUID requestKey) {
        return Optional.ofNullable(mapper.findClaimByRequest(workspaceId, consumerId, requestKey))
                .map(this::claim);
    }

    /** 按可选领取人与发布清单分页查询领取记录。 */
    @Override
    public List<Claim> listClaims(
            UUID workspaceId, UUID consumerId, UUID releaseId, ClaimFilter filter, long offset, int limit) {
        return mapper.listClaims(workspaceId, consumerId, releaseId, filter, offset, limit).stream()
                .map(this::claim)
                .toList();
    }

    /** 创建开放时的应领快照。 */
    @Override
    public void startTargets(UUID workspaceId, UUID revisionId, OffsetDateTime capturedAt) {
        mapper.startTargets(workspaceId, revisionId, capturedAt);
    }
    /** 同一事务内追加该批次的应领成员。 */
    @Override
    public void addTargets(UUID workspaceId, UUID revisionId, List<UUID> users) {
        if (!users.isEmpty()) mapper.addTargets(workspaceId, revisionId, users);
    }
    /** 先记录本次捕获，再以已落库的人员为范围冻结组织归属。 */
    @Override
    public void captureUnits(UUID ws, UUID revision) {
        mapper.beginUnitCapture(ws, revision);
        mapper.captureUnitMembers(ws, revision);
    }
    /** 清单内容项与总体去重人数来自同一次查询。 */
    @Override
    public List<Usage> usage(UUID workspaceId, UUID revisionId) {
        return mapper.usage(workspaceId, revisionId);
    }
    /** 查询已捕获的单位总量，空结果保留历史未知语义。 */
    @Override
    public UnitCounts unitCounts(UUID ws, UUID revision) {
        return mapper.unitCounts(ws, revision);
    }
    /** 分页读取每个单位的完成情况。 */
    @Override
    public List<UnitLine> unitLines(UUID ws, UUID revision, long offset, int limit, UnitFilter filter) {
        return mapper.unitLines(ws, revision, offset, limit, filter);
    }
    /** 清单修订无快照时无法推断应领总数。 */
    @Override
    public TargetCounts targetCounts(UUID workspaceId, UUID revisionId) {
        return mapper.targetCounts(workspaceId, revisionId);
    }
    /** 仅按已授权的空间和清单修订查询。 */
    @Override
    public List<MissingRecipient> missingRecipients(UUID workspaceId, UUID revisionId, long offset, int limit) {
        return mapper.missingRecipients(workspaceId, revisionId, offset, limit);
    }

    /** 按领取可见性返回清单聚合。 */
    @Override
    public List<ClaimCount> claimCounts(UUID workspaceId, UUID consumerId, UUID releaseId) {
        return mapper.claimCounts(workspaceId, consumerId, releaseId);
    }

    /** 空目录不生成空的 SQL 列表。 */
    @Override
    public List<OwnClaim> ownClaims(UUID workspaceId, UUID actorId, List<UUID> releaseIds) {
        return releaseIds.isEmpty() ? List.of() : mapper.ownClaims(workspaceId, actorId, releaseIds);
    }

    /** 写入受控领取记录。 */
    @Override
    public void createClaim(Claim claim) {
        mapper.insertClaim(claimRow(claim));
    }

    /** 以乐观锁更新领取记录，影响行数不为 1 时抛出并发冲突异常。 */
    @Override
    public Claim updateClaim(Claim claim) {
        // 乐观锁不匹配或记录不存在时抛出并发冲突
        if (mapper.updateClaim(claimRow(claim)) != 1) {
            throw new ApplicationExceptions.Conflict("领取记录已被其他请求修改，请刷新后重试");
        }
        return claim;
    }

    /** 批量作废发布清单下的有效领取记录。 */
    @Override
    public void invalidateClaims(UUID workspaceId, UUID releaseId, String reason, OffsetDateTime now) {
        mapper.invalidateClaims(workspaceId, releaseId, reason, now);
    }

    /** 追加领取访问证据事件并映射为持久化行。 */
    @Override
    public void appendClaimEvent(ClaimAccessEvent event) {
        DistributionRows.ClaimAccessEventRow row = new DistributionRows.ClaimAccessEventRow();
        row.id = event.id();
        row.workspaceId = event.workspaceId();
        row.claimId = event.claimId();
        row.actorId = event.actorId();
        row.eventType = event.eventType().name();
        row.fileId = event.fileId();
        row.detail = event.detail();
        row.occurredAt = event.occurredAt();
        mapper.insertClaimEvent(row);
    }

    /** 分页查询领取访问事件并还原为领域对象。 */
    @Override
    public List<ClaimAccessEvent> listClaimEvents(UUID workspaceId, UUID claimId, long offset, int limit) {
        return mapper.listClaimEvents(workspaceId, claimId, offset, limit).stream()
                .map(row -> new ClaimAccessEvent(
                        row.id,
                        row.workspaceId,
                        row.claimId,
                        row.actorId,
                        ClaimEventType.valueOf(row.eventType),
                        row.fileId,
                        row.detail,
                        row.occurredAt))
                .toList();
    }

    /** 按工作空间与处置 ID 查询外部副本处置记录。 */
    @Override
    public Optional<ExternalCopyDisposition> findDisposition(UUID workspaceId, UUID dispositionId) {
        return Optional.ofNullable(mapper.findDisposition(workspaceId, dispositionId))
                .map(this::disposition);
    }

    /** 幂等写入外部副本处置记录。 */
    @Override
    public void createDisposition(ExternalCopyDisposition disposition) {
        mapper.insertDisposition(dispositionRow(disposition));
    }

    /** 分页查询发布清单的外部副本处置记录。 */
    @Override
    public List<ExternalCopyDisposition> listDispositions(UUID workspaceId, UUID releaseId, long offset, int limit) {
        return mapper.listDispositions(workspaceId, releaseId, offset, limit).stream()
                .map(this::disposition)
                .toList();
    }

    /** 以乐观锁更新外部副本处置记录，冲突时抛出并发冲突异常。 */
    @Override
    public ExternalCopyDisposition updateDisposition(ExternalCopyDisposition disposition) {
        // 乐观锁不匹配或记录不存在时抛出并发冲突
        if (mapper.updateDisposition(dispositionRow(disposition)) != 1) {
            throw new ApplicationExceptions.Conflict("外部副本处置已被其他请求修改，请刷新后重试");
        }
        return disposition;
    }

    /** 将发布清单行还原为领域对象。 */
    private Release release(DistributionRows.ReleaseRow row) {
        return new Release(
                row.id,
                row.workspaceId,
                row.planId,
                ReleaseStatus.valueOf(row.status),
                row.currentRevisionNo,
                row.requestKey,
                row.createdBy,
                row.createdAt,
                row.updatedBy,
                row.updatedAt,
                row.lockVersion);
    }

    /** 将领域发布清单转换为持久化行。 */
    private DistributionRows.ReleaseRow releaseRow(Release release) {
        DistributionRows.ReleaseRow row = new DistributionRows.ReleaseRow();
        row.id = release.id();
        row.workspaceId = release.workspaceId();
        row.planId = release.planId();
        row.status = release.status().name();
        row.currentRevisionNo = release.currentRevisionNo();
        row.requestKey = release.requestKey();
        row.createdBy = release.createdBy();
        row.createdAt = release.createdAt();
        row.updatedBy = release.updatedBy();
        row.updatedAt = release.updatedAt();
        row.lockVersion = release.lockVersion();
        return row;
    }

    /** 将发布修订行还原为领域对象。 */
    private ReleaseRevision revision(DistributionRows.ReleaseRevisionRow row) {
        return new ReleaseRevision(
                row.id,
                row.workspaceId,
                row.releaseId,
                row.revisionNo,
                row.title,
                row.purpose,
                row.audience,
                row.channel,
                row.region,
                row.timezone,
                row.useFrom,
                row.useUntil,
                row.openFrom,
                row.openUntil,
                row.note,
                row.createdBy,
                row.createdAt);
    }

    /** 将领域发布修订转换为持久化行。 */
    private DistributionRows.ReleaseRevisionRow revisionRow(ReleaseRevision revision) {
        DistributionRows.ReleaseRevisionRow row = new DistributionRows.ReleaseRevisionRow();
        row.id = revision.id();
        row.workspaceId = revision.workspaceId();
        row.releaseId = revision.releaseId();
        row.revisionNo = revision.revisionNo();
        row.title = revision.title();
        row.purpose = revision.purpose();
        row.audience = revision.audience();
        row.channel = revision.channel();
        row.region = revision.region();
        row.timezone = revision.timezone();
        row.useFrom = revision.useFrom();
        row.useUntil = revision.useUntil();
        row.openFrom = revision.openFrom();
        row.openUntil = revision.openUntil();
        row.note = revision.note();
        row.createdBy = revision.createdBy();
        row.createdAt = revision.createdAt();
        return row;
    }

    /** 将清单项行还原为领域对象。 */
    private ReleaseItem item(DistributionRows.ReleaseItemRow row) {
        return new ReleaseItem(
                row.id,
                row.workspaceId,
                row.releaseRevisionId,
                row.assetId,
                row.assetVersionId,
                row.title,
                row.typeCode,
                row.createdAt);
    }

    /** 将领域清单项转换为持久化行。 */
    private DistributionRows.ReleaseItemRow itemRow(ReleaseItem item) {
        DistributionRows.ReleaseItemRow row = new DistributionRows.ReleaseItemRow();
        row.id = item.id();
        row.workspaceId = item.workspaceId();
        row.releaseRevisionId = item.releaseRevisionId();
        row.assetId = item.assetId();
        row.assetVersionId = item.assetVersionId();
        row.title = item.title();
        row.typeCode = item.typeCode();
        row.createdAt = item.createdAt();
        return row;
    }

    /** 将渠道回执行还原为领域对象。 */
    private ChannelReceipt receipt(DistributionRows.ChannelReceiptRow row) {
        return new ChannelReceipt(
                row.id,
                row.workspaceId,
                row.releaseId,
                row.releaseRevisionId,
                row.releaseItemId,
                row.assetVersionId,
                row.targetIdentity,
                row.entryUrl,
                row.evidence,
                ReceiptStatus.valueOf(row.status),
                row.verifierId,
                row.verifiedAt,
                row.note,
                row.requestKey,
                row.createdAt);
    }

    /** 将领域渠道回执转换为持久化行。 */
    private DistributionRows.ChannelReceiptRow receiptRow(ChannelReceipt receipt) {
        DistributionRows.ChannelReceiptRow row = new DistributionRows.ChannelReceiptRow();
        row.id = receipt.id();
        row.workspaceId = receipt.workspaceId();
        row.releaseId = receipt.releaseId();
        row.releaseRevisionId = receipt.releaseRevisionId();
        row.releaseItemId = receipt.releaseItemId();
        row.assetVersionId = receipt.assetVersionId();
        row.targetIdentity = receipt.targetIdentity();
        row.entryUrl = receipt.entryUrl();
        row.evidence = receipt.evidence();
        row.status = receipt.status().name();
        row.verifierId = receipt.verifierId();
        row.verifiedAt = receipt.verifiedAt();
        row.note = receipt.note();
        row.requestKey = receipt.requestKey();
        row.createdAt = receipt.createdAt();
        return row;
    }

    /** 将领取记录行还原为领域对象。 */
    private Claim claim(DistributionRows.ClaimRow row) {
        return new Claim(
                row.id,
                row.workspaceId,
                row.releaseId,
                row.releaseRevisionId,
                row.releaseItemId,
                row.assetVersionId,
                row.audience,
                row.consumerId,
                ClaimStatus.valueOf(row.status),
                row.requestKey,
                row.claimedAt,
                row.invalidatedAt,
                row.invalidationReason,
                row.lockVersion);
    }

    /** 将领域领取记录转换为持久化行。 */
    private DistributionRows.ClaimRow claimRow(Claim claim) {
        DistributionRows.ClaimRow row = new DistributionRows.ClaimRow();
        row.id = claim.id();
        row.workspaceId = claim.workspaceId();
        row.releaseId = claim.releaseId();
        row.releaseRevisionId = claim.releaseRevisionId();
        row.releaseItemId = claim.releaseItemId();
        row.assetVersionId = claim.assetVersionId();
        row.audience = claim.audience();
        row.consumerId = claim.consumerId();
        row.status = claim.status().name();
        row.requestKey = claim.requestKey();
        row.claimedAt = claim.claimedAt();
        row.invalidatedAt = claim.invalidatedAt();
        row.invalidationReason = claim.invalidationReason();
        row.lockVersion = claim.lockVersion();
        return row;
    }

    /** 将外部副本处置行还原为领域对象。 */
    private ExternalCopyDisposition disposition(DistributionRows.ExternalCopyDispositionRow row) {
        return new ExternalCopyDisposition(
                row.id,
                row.workspaceId,
                row.releaseId,
                row.releaseItemId,
                row.assetVersionId,
                row.targetIdentity,
                row.entryUrl,
                ExternalCopyStatus.valueOf(row.status),
                row.note,
                row.recordedBy,
                row.recordedAt,
                row.resolvedBy,
                row.resolvedAt,
                row.lockVersion);
    }

    /** 将领域外部副本处置转换为持久化行。 */
    private DistributionRows.ExternalCopyDispositionRow dispositionRow(ExternalCopyDisposition disposition) {
        DistributionRows.ExternalCopyDispositionRow row = new DistributionRows.ExternalCopyDispositionRow();
        row.id = disposition.id();
        row.workspaceId = disposition.workspaceId();
        row.releaseId = disposition.releaseId();
        row.releaseItemId = disposition.releaseItemId();
        row.assetVersionId = disposition.assetVersionId();
        row.targetIdentity = disposition.targetIdentity();
        row.entryUrl = disposition.entryUrl();
        row.status = disposition.status().name();
        row.note = disposition.note();
        row.recordedBy = disposition.recordedBy();
        row.recordedAt = disposition.recordedAt();
        row.resolvedBy = disposition.resolvedBy();
        row.resolvedAt = disposition.resolvedAt();
        row.lockVersion = disposition.lockVersion();
        return row;
    }
}
