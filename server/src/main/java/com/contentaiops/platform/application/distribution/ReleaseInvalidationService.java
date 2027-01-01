package com.contentaiops.platform.application.distribution;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.port.out.distribution.ContentInvalidationPort;
import com.contentaiops.platform.application.port.out.distribution.DistributionRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.distribution.ChannelReceipt;
import com.contentaiops.platform.domain.distribution.ExternalCopyDisposition;
import com.contentaiops.platform.domain.distribution.ExternalCopyStatus;
import com.contentaiops.platform.domain.distribution.ReceiptStatus;
import com.contentaiops.platform.domain.distribution.Release;
import com.contentaiops.platform.domain.distribution.ReleaseRevision;
import com.contentaiops.platform.domain.distribution.ReleaseStatus;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 撤回清单、联动失效领取并处置外部副本。 */
@Service
public class ReleaseInvalidationService implements ContentInvalidationPort {
    private final DistributionRepository distribution;
    private final WorkspaceRepository workspaces;
    private final ReleaseLookup lookup;
    private final ReleaseQueryService queries;
    private final WorkspaceAccessService access;
    private final AuditService audit;
    private final Clock clock;

    /** 注入撤回清单、联动失效领取并处置外部副本所需的协作对象。 */
    public ReleaseInvalidationService(
            DistributionRepository distribution,
            WorkspaceRepository workspaces,
            ReleaseLookup lookup,
            ReleaseQueryService queries,
            WorkspaceAccessService access,
            AuditService audit,
            Clock clock) {
        this.distribution = distribution;
        this.workspaces = workspaces;
        this.lookup = lookup;
        this.queries = queries;
        this.access = access;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * 人工撤回发布清单，同时使关联领取失效，并为已核验的外部副本生成待处置记录。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID
     * @param expectedVersion 乐观锁版本号
     * @param reason 撤回原因，不能为空
     * @param actorId 当前操作人 ID，需具备发布清单控制权限
     * @param request 请求元数据
     * @return 撤回后的发布清单详情
     */
    @Transactional
    public ReleaseDetail invalidateRelease(
            UUID workspaceId,
            UUID releaseId,
            long expectedVersion,
            String reason,
            UUID actorId,
            RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.RELEASE_CONTROL, request);
        requireReason(reason);
        // 锁定工作空间资格与发布清单行，保证撤回联动领取失效与外部副本处置的一致性
        workspaces.lockQualification(workspaceId);
        distribution.lockRelease(workspaceId, releaseId);
        Release current = lookup.requireExpectedRelease(workspaceId, releaseId, expectedVersion);
        Release invalidated = invalidateOne(current, reason.trim(), actorId, OffsetDateTime.now(clock));
        audit.recordSuccess(
                AuditContext.actor(workspaceId, actorId, request),
                AuditAction.RELEASE_INVALIDATE,
                "Release",
                invalidated.id());
        return queries.detail(invalidated, actorId, request);
    }

    /**
     * 将外部副本处置记录标记为已核验完成；已核验的记录直接返回，保持幂等。
     *
     * @param workspaceId 工作空间 ID
     * @param dispositionId 外部副本处置记录 ID
     * @param expectedVersion 乐观锁版本号，须与处置记录当前版本一致
     * @param note 核验处置说明
     * @param actorId 当前操作人 ID，需具备发布清单控制权限
     * @param request 请求元数据
     * @return 已核验的外部副本处置记录
     */
    @Transactional
    public ExternalCopyDisposition resolveDisposition(
            UUID workspaceId,
            UUID dispositionId,
            long expectedVersion,
            String note,
            UUID actorId,
            RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.RELEASE_CONTROL, request);
        ExternalCopyDisposition current = distribution
                .findDisposition(workspaceId, dispositionId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound("外部副本处置记录不存在"));
        // 乐观锁校验，避免并发核验覆盖他人填写的结果
        if (current.lockVersion() != expectedVersion) {
            throw new ApplicationExceptions.Conflict("外部副本处置已被其他请求修改，请刷新后重试");
        }
        // 已完成核验的记录视为幂等成功，不再重复写入
        if (current.status() == ExternalCopyStatus.VERIFIED) return current;
        ExternalCopyDisposition resolved =
                distribution.updateDisposition(current.verify(note, actorId, OffsetDateTime.now(clock)));
        audit.recordSuccess(
                AuditContext.actor(workspaceId, actorId, request),
                AuditAction.EXTERNAL_COPY_RESOLVE,
                "ExternalCopyDisposition",
                resolved.id());
        return resolved;
    }

    /**
     * 资产版本或许可撤回时的联动入口：查找包含该版本的发布清单并逐个撤回，使领取失效并生成外部副本处置。
     *
     * @param workspaceId 工作空间 ID
     * @param versionId 被撤回或许可失效的资产版本 ID
     * @param reason 撤回原因，为空时使用默认说明
     * @param actorId 触发撤回的操作人 ID
     * @param request 请求元数据
     * @param now 本次联动失效使用的统一时间
     */
    @Override
    public void invalidateContent(
            UUID workspaceId,
            UUID versionId,
            String reason,
            UUID actorId,
            RequestMetadata request,
            OffsetDateTime now) {
        String normalizedReason = reason == null || reason.isBlank() ? "内容版本已撤回或许可已失效" : reason.trim();
        // 锁定工作空间资格，串行化并发撤回与领取请求
        workspaces.lockQualification(workspaceId);
        List<Release> affected = distribution.listReleasesContainingVersion(workspaceId, versionId).stream()
                // 按清单 ID 固定加锁顺序，降低并发批量撤回时的死锁风险
                .sorted(Comparator.comparing(release -> release.id().toString()))
                .toList();
        for (Release candidate : affected) {
            distribution.lockRelease(workspaceId, candidate.id());
            Release release = lookup.requireRelease(workspaceId, candidate.id());
            // 已撤回清单无需重复处理
            if (release.status() == ReleaseStatus.INVALIDATED) continue;
            Release invalidated = invalidateOne(release, normalizedReason, actorId, now);
            audit.recordSuccess(
                    AuditContext.actor(workspaceId, actorId, request),
                    AuditAction.RELEASE_INVALIDATE,
                    "Release",
                    invalidated.id());
        }
    }

    /**
     * 将单个发布清单置为已撤回，同时失效其名下有效领取，并按已核验回执去重生成待处置的外部副本记录。
     *
     * @param release 待撤回的发布清单
     * @param reason 撤回原因
     * @param actorId 操作人 ID
     * @param now 操作时间
     * @return 撤回后的发布清单；已撤回时原样返回
     */
    private Release invalidateOne(Release release, String reason, UUID actorId, OffsetDateTime now) {
        if (release.status() == ReleaseStatus.INVALIDATED) return release;
        Release invalidated = distribution.updateRelease(release.invalidate(actorId, now));
        // 联动失效该清单下所有有效领取
        distribution.invalidateClaims(release.workspaceId(), release.id(), reason, now);
        ReleaseRevision revision = lookup.currentRevision(release);
        List<ChannelReceipt> receipts = distribution.listReceipts(release.workspaceId(), release.id(), revision.id());
        Set<String> seen = new LinkedHashSet<>();
        for (ChannelReceipt receipt : receipts) {
            // 仅已核验回执代表外部渠道曾正式发布，需要生成外部副本处置
            if (receipt.status() != ReceiptStatus.VERIFIED) continue;
            // 按内容项、目标标识和版本组合去重，避免同一外部副本重复生成处置任务
            String key = receipt.releaseItemId() + "|" + receipt.targetIdentity() + "|" + receipt.assetVersionId();
            if (!seen.add(key)) continue;
            distribution.createDisposition(ExternalCopyDisposition.pending(
                    release.workspaceId(),
                    release.id(),
                    receipt.releaseItemId(),
                    receipt.assetVersionId(),
                    receipt.targetIdentity(),
                    receipt.entryUrl(),
                    actorId,
                    now));
        }
        return invalidated;
    }

    /**
     * 校验撤回原因不能为空。
     *
     * @param reason 撤回原因
     */
    private void requireReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new ApplicationExceptions.BadRequest("撤回原因不能为空");
        }
    }
}
