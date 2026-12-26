package com.contentaiops.platform.application.feedback;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.pagination.PageResult;
import com.contentaiops.platform.application.planning.PlanningApplicationService;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.application.port.out.asset.AssetVersionRepository;
import com.contentaiops.platform.application.port.out.distribution.DistributionRepository;
import com.contentaiops.platform.application.port.out.feedback.FeedbackRepository;
import com.contentaiops.platform.application.port.out.planning.PlanningRepository;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.application.workspace.WorkspaceContext;
import com.contentaiops.platform.domain.asset.AssetStatus;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.distribution.Claim;
import com.contentaiops.platform.domain.distribution.Release;
import com.contentaiops.platform.domain.distribution.ReleaseItem;
import com.contentaiops.platform.domain.distribution.ReleaseRevision;
import com.contentaiops.platform.domain.feedback.Feedback;
import com.contentaiops.platform.domain.feedback.FeedbackAction;
import com.contentaiops.platform.domain.feedback.FeedbackActionType;
import com.contentaiops.platform.domain.feedback.FeedbackEvent;
import com.contentaiops.platform.domain.feedback.FeedbackEventType;
import com.contentaiops.platform.domain.feedback.FeedbackStatus;
import com.contentaiops.platform.domain.planning.PlanStatus;
import com.contentaiops.platform.domain.planning.PreparationPlan;
import com.contentaiops.platform.domain.planning.RequirementSnapshot;
import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 编排反馈登记、绑定版本或领取场景、转修订/下一轮需求、关闭、不采纳和重开。 */
@Service
public class FeedbackApplicationService {
    private final FeedbackRepository feedbacks;
    private final DistributionRepository distribution;
    private final PlanningApplicationService planning;
    private final PlanningRepository planRepository;
    private final AssetRepository assets;
    private final AssetVersionRepository versions;
    private final WorkspaceAccessService access;
    private final AuditService audit;
    private final Clock clock;

    /** 创建反馈应用服务并注入反馈、分发、计划、资产、权限、审计与时钟依赖。 */
    public FeedbackApplicationService(
            FeedbackRepository feedbacks,
            DistributionRepository distribution,
            PlanningApplicationService planning,
            PlanningRepository planRepository,
            AssetRepository assets,
            AssetVersionRepository versions,
            WorkspaceAccessService access,
            AuditService audit,
            Clock clock) {
        this.feedbacks = feedbacks;
        this.distribution = distribution;
        this.planning = planning;
        this.planRepository = planRepository;
        this.assets = assets;
        this.versions = versions;
        this.access = access;
        this.audit = audit;
        this.clock = clock;
    }

    /** 登记绑定资产版本（可选发布清单与领取记录）的使用反馈，幂等键重复提交返回已登记反馈。 */
    @Transactional
    public FeedbackDetail create(
            UUID workspaceId,
            UUID assetId,
            UUID versionId,
            UUID releaseId,
            UUID claimId,
            String scenario,
            String content,
            UUID requestKey,
            UUID actorId,
            RequestMetadata request) {
        // 校验反馈创建权限与幂等键必填
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FEEDBACK_CREATE, request);
        if (requestKey == null) throw new ApplicationExceptions.BadRequest("反馈幂等键不能为空");
        // 幂等检查：同一请求键仅允许重放相同登记内容
        Feedback existing =
                feedbacks.findByRequest(workspaceId, actorId, requestKey).orElse(null);
        if (existing != null) {
            if (!sameCreateRequest(existing, assetId, versionId, releaseId, claimId, scenario, content)) {
                throw new ApplicationExceptions.Conflict("同一幂等键不能用于不同的反馈");
            }
            return detail(existing);
        }
        versions.find(workspaceId, assetId, versionId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound("反馈绑定的资产版本不存在"));
        Claim claim = null;
        UUID resolvedReleaseId = releaseId;
        // 关联领取记录时校验版本一致、领取归属与清单一致，并推导未显式传入的清单 ID
        if (claimId != null) {
            claim = distribution
                    .findClaim(workspaceId, claimId)
                    .orElseThrow(() -> new ApplicationExceptions.NotFound("反馈关联的领取记录不存在"));
            if (!claim.assetVersionId().equals(versionId)) {
                throw new ApplicationExceptions.BadRequest("反馈版本与领取记录不一致");
            }
            // 非反馈管理员只能关联本人领取的记录，否则按不存在隐藏
            if (!context.membership().allows(WorkspacePermission.FEEDBACK_MANAGE)
                    && !claim.consumerId().equals(actorId)) {
                throw new ApplicationExceptions.NotFound("领取记录不存在");
            }
            if (resolvedReleaseId == null) resolvedReleaseId = claim.releaseId();
            if (!claim.releaseId().equals(resolvedReleaseId)) {
                throw new ApplicationExceptions.BadRequest("反馈清单与领取记录不一致");
            }
        }
        if (resolvedReleaseId != null)
            verifyReleaseBinding(workspaceId, resolvedReleaseId, assetId, versionId, context);
        OffsetDateTime now = OffsetDateTime.now(clock);
        Feedback feedback = Feedback.create(
                workspaceId,
                assetId,
                versionId,
                resolvedReleaseId,
                claimId,
                scenario,
                content,
                actorId,
                requestKey,
                now);
        feedbacks.create(feedback);
        // 追加创建事件时间线并记录成功审计
        feedbacks.appendEvent(FeedbackEvent.create(
                workspaceId, feedback.id(), actorId, FeedbackEventType.CREATED, "提交绑定资产版本的使用反馈", now));
        audit.recordSuccess(
                AuditContext.actor(workspaceId, actorId, request),
                AuditAction.FEEDBACK_CREATE,
                "Feedback",
                feedback.id());
        return detail(feedback);
    }

    /** 分页查询工作空间反馈列表，仅具备广泛阅读角色时可查看全部反馈。 */
    @Transactional(readOnly = true)
    public PageResult<Feedback> list(
            UUID workspaceId, FeedbackStatus status, PageRequest page, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FEEDBACK_READ, request);
        // 非运营/发布/查看角色仅能查询本人提交的反馈
        UUID reporterId = isBroadReader(context.membership()) ? null : actorId;
        return PageResult.fromFetched(
                feedbacks.list(workspaceId, reporterId, status, page.offset(), page.fetchSize()), page);
    }

    /** 查询单条反馈详情（含行动与时间线），并校验可见范围。 */
    @Transactional(readOnly = true)
    public FeedbackDetail detail(UUID workspaceId, UUID feedbackId, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FEEDBACK_READ, request);
        Feedback feedback = requireFeedback(workspaceId, feedbackId);
        requireVisible(context, feedback);
        return detail(feedback);
    }

    /** 对反馈执行分流处理，记录分流备注并追加时间线事件。 */
    @Transactional
    public FeedbackDetail triage(
            UUID workspaceId,
            UUID feedbackId,
            long expectedVersion,
            String note,
            UUID actorId,
            RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FEEDBACK_MANAGE, request);
        Feedback current = locked(workspaceId, feedbackId, expectedVersion);
        OffsetDateTime now = OffsetDateTime.now(clock);
        // 执行分流状态流转，持久化并写入时间线与审计
        Feedback updated = feedbacks.update(current.triage(actorId, note, now));
        feedbacks.appendEvent(
                FeedbackEvent.create(workspaceId, feedbackId, actorId, FeedbackEventType.TRIAGED, note, now));
        record(context, actorId, feedbackId, request);
        return detail(updated);
    }

    /** 登记反馈处置行动：修订指定资产、转入草稿计划下一轮需求或标记不处理。 */
    @Transactional
    public FeedbackDetail act(
            UUID workspaceId,
            UUID feedbackId,
            long expectedVersion,
            FeedbackActionType actionType,
            String summary,
            UUID targetAssetId,
            UUID planId,
            String requirementTitle,
            String requirementType,
            int quantity,
            OffsetDateTime deadlineAt,
            UUID actorId,
            RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FEEDBACK_MANAGE, request);
        Feedback current = locked(workspaceId, feedbackId, expectedVersion);
        if (actionType == null) throw new ApplicationExceptions.BadRequest("反馈行动类型不能为空");
        UUID resolvedPlanId = null;
        UUID resolvedRequirementId = null;
        if (actionType == FeedbackActionType.REVISION) {
            // 修订行动必须指向存在且未撤回的目标资产
            if (targetAssetId == null) throw new ApplicationExceptions.BadRequest("修订行动必须指定目标资产");
            var asset = assets.findById(workspaceId, targetAssetId)
                    .orElseThrow(() -> new ApplicationExceptions.NotFound("修订目标资产不存在"));
            if (asset.status() == AssetStatus.WITHDRAWN) {
                throw new ApplicationExceptions.Conflict("已撤回资产不能作为修订目标");
            }
        } else if (actionType == FeedbackActionType.NEXT_ROUND) {
            // 转下一轮需求必须提供计划与需求要素，且仅允许写入草稿计划
            if (planId == null || requirementTitle == null || requirementType == null || deadlineAt == null) {
                throw new ApplicationExceptions.BadRequest("转下一轮需求必须提供计划、标题、类型和截止时间");
            }
            PreparationPlan targetPlan = planRepository
                    .findPlan(workspaceId, planId)
                    .orElseThrow(() -> new ApplicationExceptions.NotFound("下一轮计划不存在"));
            if (targetPlan.status() != PlanStatus.DRAFT) {
                throw new ApplicationExceptions.Conflict("反馈只能转入草稿计划，下一轮需求不能修改当前进行中的计划");
            }
            // 在目标计划中创建关联反馈的需求，并记录生成的计划与需求 ID
            RequirementSnapshot created = planning.createRequirement(
                    workspaceId,
                    planId,
                    "feedback-" + feedbackId,
                    requirementTitle,
                    requirementType,
                    quantity,
                    true,
                    deadlineAt,
                    List.of("FEEDBACK_ADDRESSED", "CONTENT_CORRECT"),
                    summary == null ? "由反馈转入下一轮计划" : summary,
                    actorId,
                    request);
            resolvedPlanId = planId;
            resolvedRequirementId = created.requirement().id();
        } else if (targetAssetId != null || planId != null) {
            throw new ApplicationExceptions.BadRequest("不处理行动不能关联修订资产或下一轮计划");
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        FeedbackAction action = FeedbackAction.create(
                workspaceId,
                feedbackId,
                actionType,
                summary,
                targetAssetId,
                resolvedPlanId,
                resolvedRequirementId,
                actorId,
                now);
        feedbacks.createAction(action);
        // 更新反馈为已处置状态，并追加处置事件与审计
        Feedback updated = feedbacks.update(current.actioned(actorId, now));
        feedbacks.appendEvent(FeedbackEvent.create(
                workspaceId,
                feedbackId,
                actorId,
                FeedbackEventType.ACTIONED,
                actionType.name() + "：" + summary.trim(),
                now));
        record(context, actorId, feedbackId, request);
        return detail(updated);
    }

    /** 关闭反馈并记录解决结果；已关闭时保持幂等直接返回当前详情。 */
    @Transactional
    public FeedbackDetail close(
            UUID workspaceId,
            UUID feedbackId,
            long expectedVersion,
            String resolution,
            UUID actorId,
            RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FEEDBACK_MANAGE, request);
        Feedback current = locked(workspaceId, feedbackId, expectedVersion);
        // 重复关闭直接返回，避免重复写入事件
        if (current.status() == FeedbackStatus.CLOSED) return detail(current);
        OffsetDateTime now = OffsetDateTime.now(clock);
        Feedback updated = feedbacks.update(current.close(actorId, resolution, now));
        feedbacks.appendEvent(
                FeedbackEvent.create(workspaceId, feedbackId, actorId, FeedbackEventType.CLOSED, resolution, now));
        record(context, actorId, feedbackId, request);
        return detail(updated);
    }

    /** 不采纳反馈并记录原因，追加不采纳事件与审计。 */
    @Transactional
    public FeedbackDetail reject(
            UUID workspaceId,
            UUID feedbackId,
            long expectedVersion,
            String reason,
            UUID actorId,
            RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FEEDBACK_MANAGE, request);
        Feedback current = locked(workspaceId, feedbackId, expectedVersion);
        OffsetDateTime now = OffsetDateTime.now(clock);
        Feedback updated = feedbacks.update(current.reject(actorId, reason, now));
        feedbacks.appendEvent(
                FeedbackEvent.create(workspaceId, feedbackId, actorId, FeedbackEventType.REJECTED, reason, now));
        record(context, actorId, feedbackId, request);
        return detail(updated);
    }

    /** 重新打开已关闭或不采纳的反馈并记录原因，追加重开事件与审计。 */
    @Transactional
    public FeedbackDetail reopen(
            UUID workspaceId,
            UUID feedbackId,
            long expectedVersion,
            String reason,
            UUID actorId,
            RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.FEEDBACK_MANAGE, request);
        Feedback current = locked(workspaceId, feedbackId, expectedVersion);
        OffsetDateTime now = OffsetDateTime.now(clock);
        Feedback updated = feedbacks.update(current.reopen(actorId, reason, now));
        feedbacks.appendEvent(
                FeedbackEvent.create(workspaceId, feedbackId, actorId, FeedbackEventType.REOPENED, reason, now));
        record(context, actorId, feedbackId, request);
        return detail(updated);
    }

    /** 校验反馈关联的发布清单存在、当前成员可访问该受众组且清单包含对应资产版本。 */
    private void verifyReleaseBinding(
            UUID workspaceId, UUID releaseId, UUID assetId, UUID versionId, WorkspaceContext context) {
        Release release = distribution
                .findRelease(workspaceId, releaseId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound("反馈关联的发布清单不存在"));
        ReleaseRevision revision = distribution
                .findRevision(workspaceId, releaseId, release.currentRevisionNo())
                .orElseThrow(() -> new ApplicationExceptions.NotFound("发布清单修订不存在"));
        // 非反馈管理员只能关联所属受众组的发布清单
        if (!context.membership().allows(WorkspacePermission.FEEDBACK_MANAGE)
                && !context.membership().belongsToAudience(revision.audience())) {
            throw new ApplicationExceptions.Forbidden("当前成员受众组不能关联该发布清单");
        }
        List<ReleaseItem> items = distribution.listItems(workspaceId, revision.id());
        // 反馈绑定的资产与版本必须出现在该清单当前修订条目中
        boolean matched = items.stream()
                .anyMatch(item ->
                        item.assetId().equals(assetId) && item.assetVersionId().equals(versionId));
        if (!matched) throw new ApplicationExceptions.BadRequest("反馈版本不在关联发布清单中");
    }

    /** 组装反馈详情，补充行动记录与完整事件时间线。 */
    private FeedbackDetail detail(Feedback feedback) {
        return new FeedbackDetail(
                feedback,
                feedbacks.listActions(feedback.workspaceId(), feedback.id()),
                feedbacks.listEvents(feedback.workspaceId(), feedback.id()));
    }

    /** 查询反馈并校验乐观锁版本号，防止并发覆盖。 */
    private Feedback locked(UUID workspaceId, UUID feedbackId, long expectedVersion) {
        Feedback current = requireFeedback(workspaceId, feedbackId);
        if (current.lockVersion() != expectedVersion) {
            throw new ApplicationExceptions.Conflict("反馈已被其他请求修改，请刷新后重试");
        }
        return current;
    }

    /** 按工作空间与反馈 ID 查询反馈，不存在时抛出 404。 */
    private Feedback requireFeedback(UUID workspaceId, UUID feedbackId) {
        return feedbacks.find(workspaceId, feedbackId).orElseThrow(() -> new ApplicationExceptions.NotFound("反馈不存在"));
    }

    /** 非广泛阅读角色只能查看本人提交的反馈，其余按不存在隐藏。 */
    private void requireVisible(WorkspaceContext context, Feedback feedback) {
        if (!isBroadReader(context.membership()) && !feedback.reporterId().equals(context.actorId())) {
            throw new ApplicationExceptions.NotFound("反馈不存在");
        }
    }

    /** 判断成员是否属于可查看全部反馈的运营/发布/查看角色。 */
    private boolean isBroadReader(WorkspaceMembership membership) {
        return membership.roles().stream()
                .anyMatch(Set.of(WorkspaceRole.OPERATOR, WorkspaceRole.PUBLISHER, WorkspaceRole.VIEWER)::contains);
    }

    /** 记录反馈管理操作成功审计。 */
    private void record(WorkspaceContext context, UUID actorId, UUID feedbackId, RequestMetadata request) {
        audit.recordSuccess(
                AuditContext.actor(context.workspaceId(), actorId, request),
                AuditAction.FEEDBACK_MANAGE,
                "Feedback",
                feedbackId);
    }

    /** 比较已存在反馈与本次创建请求的各绑定字段，用于幂等重放一致性校验。 */
    private boolean sameCreateRequest(
            Feedback existing,
            UUID assetId,
            UUID versionId,
            UUID releaseId,
            UUID claimId,
            String scenario,
            String content) {
        return existing.assetId().equals(assetId)
                && existing.assetVersionId().equals(versionId)
                && (releaseId == null || Objects.equals(existing.releaseId(), releaseId))
                && Objects.equals(existing.claimId(), claimId)
                && existing.scenario().equals(scenario == null ? "" : scenario.trim())
                && existing.content().equals(content == null ? "" : content.trim());
    }
}
