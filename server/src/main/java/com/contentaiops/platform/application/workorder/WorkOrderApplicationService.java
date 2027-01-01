package com.contentaiops.platform.application.workorder;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.extension.CoverageExtensions;
import com.contentaiops.platform.application.extension.IndustryQuality;
import com.contentaiops.platform.application.extension.IndustryQuality.Stage;
import com.contentaiops.platform.application.file.DownloadedFile;
import com.contentaiops.platform.application.file.FileDownloadPolicy;
import com.contentaiops.platform.application.pagination.*;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.application.port.out.asset.AssetVersionRepository;
import com.contentaiops.platform.application.port.out.file.AssetFileRepository;
import com.contentaiops.platform.application.port.out.file.ContentFileRepository;
import com.contentaiops.platform.application.port.out.file.FileStorage;
import com.contentaiops.platform.application.port.out.planning.PlanningRepository;
import com.contentaiops.platform.application.port.out.workorder.WorkOrderRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workspace.ContentScope;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.application.workspace.WorkspaceContext;
import com.contentaiops.platform.domain.asset.*;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.file.*;
import com.contentaiops.platform.domain.planning.*;
import com.contentaiops.platform.domain.workorder.*;
import com.contentaiops.platform.domain.workspace.*;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 编排制作单分派、不可变稿件提交、独立审核、取消和正式发布。 */
@Service
public class WorkOrderApplicationService {
    /** 已启用的行业规则与历史绑定。 */
    private final CoverageExtensions industry;
    /** 复用资产版本的行业检查。 */
    private final IndustryQuality quality;

    private final WorkOrderRepository orders;
    private final PlanningRepository planning;
    private final AssetRepository assets;
    private final AssetVersionRepository versions;
    private final AssetFileRepository attachments;
    private final ContentFileRepository files;
    private final FileStorage storage;
    private final WorkspaceRepository workspaces;
    private final WorkspaceAccessService access;
    private final AuditService audit;
    private final Clock clock;

    /** 注入制作单仓储、计划与资产相关端口、文件存储、成员服务、审计服务与系统时钟。 */
    public WorkOrderApplicationService(
            WorkOrderRepository orders,
            PlanningRepository planning,
            AssetRepository assets,
            AssetVersionRepository versions,
            AssetFileRepository attachments,
            ContentFileRepository files,
            FileStorage storage,
            WorkspaceRepository workspaces,
            WorkspaceAccessService access,
            AuditService audit,
            Clock clock,
            CoverageExtensions industry,
            IndustryQuality quality) {
        this.quality = quality;
        this.industry = industry;
        this.orders = orders;
        this.planning = planning;
        this.assets = assets;
        this.versions = versions;
        this.attachments = attachments;
        this.files = files;
        this.storage = storage;
        this.workspaces = workspaces;
        this.access = access;
        this.audit = audit;
        this.clock = clock;
    }

    /** 分页查询制作单列表，按当前成员权限范围过滤并补充受派成员展示名。 */
    @Transactional(readOnly = true)
    public PageResult<WorkOrderView> list(
            UUID workspaceId,
            WorkOrderStatus status,
            boolean overview,
            PageRequest page,
            UUID actorId,
            RequestMetadata request) {
        // 校验制作单查看权限，并按角色推导列表可见范围
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.WORK_ORDER_READ, request);
        List<WorkOrder> fetched = orders.list(
                workspaceId,
                actorId,
                ContentScope.workOrderScope(context.membership()),
                status,
                overview ? WorkOrderRepository.Priority.forMember(context.membership()) : null,
                page.offset(),
                page.fetchSize());
        PageResult<WorkOrder> pageResult = PageResult.fromFetched(fetched, page);
        // 批量查询展示名，避免逐条制作单重复查询
        Map<UUID, String> displayNames = displayNames(workspaceId, pageResult.items());
        return new PageResult<>(
                pageResult.items().stream()
                        .map(order -> view(order, displayNames))
                        .toList(),
                pageResult.page(),
                pageResult.size(),
                pageResult.hasMore());
    }

    /** 查看制作单详情（含稿件版本、审核记录和时间线），并通过制作单可见性校验。 */
    @Transactional(readOnly = true)
    public WorkOrderDetail detail(UUID workspaceId, UUID workOrderId, UUID actorId, RequestMetadata request) {
        // 校验读取权限与制作单可见性
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.WORK_ORDER_READ, request);
        WorkOrder order = requireOrder(workspaceId, workOrderId);
        requireVisible(context, order);
        return new WorkOrderDetail(
                view(order),
                orders.listDeliverables(workspaceId, workOrderId),
                orders.listReviews(workspaceId, workOrderId),
                orders.listEvents(workspaceId, workOrderId),
                order.typeRule() != null && order.typeRule().industry() != null
                        ? quality.deliveries(workspaceId, workOrderId)
                        : Map.of());
    }

    /** 分页查询可分派成员，仅保留激活且具备制作执行或审核权限的成员。 */
    @Transactional(readOnly = true)
    public PageResult<WorkOrderCandidate> candidates(
            UUID workspaceId, PageRequest page, UUID actorId, RequestMetadata request) {
        // 校验制作单创建权限后查询候选成员
        access.require(workspaceId, actorId, WorkspacePermission.WORK_ORDER_CREATE, request);
        List<WorkspaceMembership> fetched =
                workspaces.findWorkOrderCandidates(workspaceId, page.offset(), page.fetchSize());
        // 过滤无效成员并映射出制作、审核能力标记
        List<WorkOrderCandidate> mapped = fetched.stream()
                .filter(WorkspaceMembership::isActive)
                .filter(member -> member.allows(WorkspacePermission.WORK_ORDER_EXECUTE)
                        || member.allows(WorkspacePermission.WORK_ORDER_REVIEW))
                .map(member -> new WorkOrderCandidate(
                        member.userId(),
                        member.username(),
                        member.displayName(),
                        member.allows(WorkspacePermission.WORK_ORDER_EXECUTE),
                        member.allows(WorkspacePermission.WORK_ORDER_REVIEW)))
                .toList();
        return PageResult.fromFetched(mapped, page);
    }

    /** 从开放缺口创建制作单：幂等校验、计划与缺口加锁、需求与成员校验、预占缺口份额并创建暂存资产。 */
    @Transactional
    public WorkOrderView create(
            UUID workspaceId,
            UUID gapId,
            UUID requirementRevisionId,
            WorkOrderPath path,
            String title,
            String formatSpec,
            int quantity,
            UUID assigneeId,
            UUID reviewerId,
            OffsetDateTime dueAt,
            UUID targetAssetId,
            UUID requestKey,
            UUID actorId,
            RequestMetadata request) {
        // 校验制作单创建权限，并限制路径与幂等键必填
        access.require(workspaceId, actorId, WorkspacePermission.WORK_ORDER_CREATE, request);
        if (path == null || path == WorkOrderPath.REUSE) {
            throw new ApplicationExceptions.BadRequest("制作单路径只能是 CREATE、REVISE 或 SOURCE");
        }
        if (requestKey == null) throw new ApplicationExceptions.BadRequest("制作单幂等键不能为空");
        // 幂等校验：同一操作人的幂等键只能对应同一创建请求，否则返回已创建制作单
        WorkOrder existing =
                orders.findByRequest(workspaceId, actorId, requestKey).orElse(null);
        if (existing != null) {
            if (!sameCreateRequest(
                    existing,
                    gapId,
                    requirementRevisionId,
                    path,
                    title,
                    formatSpec,
                    quantity,
                    assigneeId,
                    reviewerId,
                    dueAt,
                    targetAssetId)) {
                throw new ApplicationExceptions.Conflict("同一幂等键不能用于不同的制作单");
            }
            return view(existing);
        }
        // 读取缺口所属计划后依次锁定计划与缺口，再重新读取最新缺口状态
        Gap snapshot =
                planning.findGap(workspaceId, gapId).orElseThrow(() -> new ApplicationExceptions.NotFound("缺口不存在"));
        workspaces.lockQualification(workspaceId);
        planning.lockPlan(workspaceId, snapshot.planId());
        planning.lockGap(workspaceId, gapId);
        Gap gap = planning.findGap(workspaceId, gapId).orElseThrow(() -> new ApplicationExceptions.NotFound("缺口不存在"));
        PreparationPlan plan = planning.findPlan(workspaceId, snapshot.planId())
                .orElseThrow(() -> new ApplicationExceptions.NotFound("计划不存在"));
        // 校验计划启用、缺口开放、需求修订匹配、数量与可派份额
        if (plan.status() != PlanStatus.ACTIVE) {
            throw new ApplicationExceptions.Conflict("只有已启用计划可以创建制作单");
        }
        if (gap.status() != GapStatus.OPEN) {
            throw new ApplicationExceptions.Conflict("缺口已满足，不能继续创建制作单");
        }
        if (!Objects.equals(gap.requirementRevisionId(), requirementRevisionId)) {
            throw new ApplicationExceptions.Conflict("需求已修订，请刷新缺口后重新计算覆盖");
        }
        if (quantity != 1) {
            throw new ApplicationExceptions.BadRequest("首期每张制作单固定为 1 份，请按交付单元拆单");
        }
        if (gap.availableForOrder() < quantity) {
            throw new ApplicationExceptions.Conflict("制作数量超过缺口可派份额，请刷新缺口");
        }
        // 原批次输入已变化时，直接请求也必须拒绝继续占用旧缺口。
        var basis = planning.findRun(workspaceId, plan.id(), gap.latestRunId())
                .orElseThrow(() -> new ApplicationExceptions.Conflict("缺口缺少可核实计算批次，请重新计算覆盖"));
        Object epoch = basis.inputWatermark().get("inputEpoch");
        if (!(epoch instanceof Number value)
                || value.longValue() != planning.inputEpoch(workspaceId)
                || basis.planRevisionNo() != plan.revisionNo()
                || !CoverageCalculator.RULES_VERSION.equals(basis.rulesVersion())) {
            throw new ApplicationExceptions.Conflict("覆盖输入已经过时，请重新计算后创建制作单");
        }
        // 校验缺口依据的需求当前仍为有效且必选，并锁定对应修订
        RequirementSnapshot requirement = planning.findCurrentSnapshot(workspaceId, plan.id(), gap.requirementId())
                .orElseThrow(() -> new ApplicationExceptions.NotFound("缺口对应需求不存在"));
        if (requirement.requirement().status() != RequirementStatus.ACTIVE
                || !requirement.revision().required()
                || !requirement.revision().id().equals(requirementRevisionId)) {
            throw new ApplicationExceptions.Conflict("缺口所依据的需求已失效，请重新计算覆盖");
        }
        industry.checkOrder(workspaceId, requirementRevisionId);
        // 校验目标资产与制作人、审核人成员资格
        validateTargetAsset(workspaceId, path, targetAssetId);
        validateMembers(workspaceId, assigneeId, reviewerId);
        // 交付截止时间统一按 UTC 比较，须晚于当前时间、不晚于使用窗口开始和需求截止时间
        OffsetDateTime now = OffsetDateTime.now(clock);
        OffsetDateTime normalizedDue = dueAt == null ? null : dueAt.withOffsetSameInstant(ZoneOffset.UTC);
        if (normalizedDue == null || !normalizedDue.isAfter(now) || normalizedDue.isAfter(plan.useFrom())) {
            throw new ApplicationExceptions.BadRequest("交付截止时间必须晚于当前时间且不得晚于使用窗口开始时间");
        }
        if (normalizedDue.isAfter(requirement.revision().deadlineAt())) {
            throw new ApplicationExceptions.BadRequest("交付截止时间不得晚于需求修订的截止时间");
        }
        // 为制作单创建暂存资产，并基于缺口快照构造制作单
        UUID stagingId = createStagingAsset(workspaceId, title, assigneeId, path, now);
        WorkOrder order = WorkOrder.create(
                workspaceId,
                plan.id(),
                gap.requirementId(),
                requirementRevisionId,
                gap.latestRunId(),
                gap.id(),
                requestKey,
                path,
                title,
                requirement.revision().typeCode(),
                requirement.revision().matchFields(),
                requirement.revision().typeRule(),
                formatSpec,
                quantity,
                plan.purpose(),
                plan.audience(),
                plan.channel(),
                plan.region(),
                plan.useFrom(),
                plan.useUntil(),
                assigneeId,
                reviewerId,
                normalizedDue,
                requirement.revision().deadlineAt(),
                requirement.revision().acceptanceItems(),
                stagingId,
                targetAssetId,
                actorId,
                now);
        // 预占缺口可派份额后再保存制作单，确保并发下不超派
        Gap reserved = gap.reserve(quantity, now);
        planning.updateGap(reserved);
        orders.create(order);
        appendEvent(order, actorId, WorkOrderEventType.CREATED, "从缺口创建制作单", now);
        record(order, actorId, AuditAction.WORK_ORDER_CREATE, request);
        return view(order);
    }

    /** 调整制作人、审核人和交付截止时间；转为待分派时清空暂存资产创建人。 */
    @Transactional
    public WorkOrderView assign(
            UUID workspaceId,
            UUID workOrderId,
            long expectedVersion,
            UUID assigneeId,
            UUID reviewerId,
            OffsetDateTime dueAt,
            UUID actorId,
            RequestMetadata request) {
        // 校验制作单管理权限，加锁并校验乐观锁版本
        access.require(workspaceId, actorId, WorkspacePermission.WORK_ORDER_MANAGE, request);
        workspaces.lockQualification(workspaceId);
        WorkOrder current = locked(workspaceId, workOrderId, expectedVersion);
        industry.checkOrder(workspaceId, current.requirementRevisionId());
        // 校验成员资格及新的截止时间约束
        validateMembers(workspaceId, assigneeId, reviewerId);
        OffsetDateTime normalizedDue = dueAt == null ? null : dueAt.withOffsetSameInstant(ZoneOffset.UTC);
        if (normalizedDue == null || !normalizedDue.isAfter(OffsetDateTime.now(clock))) {
            throw new ApplicationExceptions.BadRequest("交付截止时间必须晚于当前时间");
        }
        if (normalizedDue.isAfter(current.useFrom())) {
            throw new ApplicationExceptions.BadRequest("交付截止时间不得晚于使用窗口开始时间");
        }
        if (normalizedDue.isAfter(current.requirementDeadlineAt())) {
            throw new ApplicationExceptions.BadRequest("交付截止时间不得晚于制作单冻结的需求截止时间");
        }
        WorkOrder updated = current.assign(assigneeId, reviewerId, normalizedDue, actorId, OffsetDateTime.now(clock));
        orders.update(updated);
        // 暂存资产创建人与制作人保持一致，转待分派时清除
        if (assigneeId == null) assets.clearCreator(workspaceId, updated.stagingAssetId());
        else assets.replaceCreator(workspaceId, updated.stagingAssetId(), assigneeId);
        appendEvent(
                updated,
                actorId,
                WorkOrderEventType.ASSIGNED,
                assigneeId == null ? "转为待分派" : "分派给制作人 " + assigneeId,
                OffsetDateTime.now(clock));
        record(updated, actorId, AuditAction.WORK_ORDER_UPDATE, request);
        return view(updated);
    }

    /** 制作人接单，校验执行权限与乐观锁并将暂存资产创建人替换为接单人。 */
    @Transactional
    public WorkOrderView accept(
            UUID workspaceId, UUID workOrderId, long expectedVersion, UUID actorId, RequestMetadata request) {
        // 校验制作执行权限并锁定制作单校验版本
        access.require(workspaceId, actorId, WorkspacePermission.WORK_ORDER_EXECUTE, request);
        workspaces.lockQualification(workspaceId);
        WorkOrder current = locked(workspaceId, workOrderId, expectedVersion);
        OffsetDateTime now = OffsetDateTime.now(clock);
        industry.checkOrder(workspaceId, current.requirementRevisionId());
        WorkOrder updated = current.accept(actorId, now);
        orders.update(updated);
        // 接单人成为暂存资产的创建人
        assets.replaceCreator(workspaceId, updated.stagingAssetId(), actorId);
        appendEvent(updated, actorId, WorkOrderEventType.ACCEPTED, "制作人接单并将开始制作", now);
        record(updated, actorId, AuditAction.WORK_ORDER_UPDATE, request);
        return view(updated);
    }

    /** 制作人拒单，记录原因并退回待分派、清空暂存资产创建人。 */
    @Transactional
    public WorkOrderView reject(
            UUID workspaceId,
            UUID workOrderId,
            long expectedVersion,
            String reason,
            UUID actorId,
            RequestMetadata request) {
        // 校验制作执行权限并锁定制作单校验版本
        access.require(workspaceId, actorId, WorkspacePermission.WORK_ORDER_EXECUTE, request);
        workspaces.lockQualification(workspaceId);
        WorkOrder current = locked(workspaceId, workOrderId, expectedVersion);
        OffsetDateTime now = OffsetDateTime.now(clock);
        WorkOrder updated = current.reject(actorId, reason, now);
        orders.update(updated);
        // 拒单后清空暂存资产创建人，等待重新分派
        assets.clearCreator(workspaceId, updated.stagingAssetId());
        appendEvent(updated, actorId, WorkOrderEventType.REJECTED, reason, now);
        record(updated, actorId, AuditAction.WORK_ORDER_UPDATE, request);
        return view(updated);
    }

    /** 取消制作单并释放其已预占的缺口份额。 */
    @Transactional
    public WorkOrderView cancel(
            UUID workspaceId,
            UUID workOrderId,
            long expectedVersion,
            String reason,
            UUID actorId,
            RequestMetadata request) {
        // 校验制作单管理权限，加锁并校验乐观锁版本
        access.require(workspaceId, actorId, WorkspacePermission.WORK_ORDER_MANAGE, request);
        workspaces.lockQualification(workspaceId);
        WorkOrder current = locked(workspaceId, workOrderId, expectedVersion);
        OffsetDateTime now = OffsetDateTime.now(clock);
        WorkOrder updated = current.cancel(reason, actorId, now);
        orders.update(updated);
        // 锁定对应缺口并释放本制作单预占的数量，清理暂存资产创建人
        Gap gap = planning.lockGap(workspaceId, updated.gapId())
                .orElseThrow(() -> new ApplicationExceptions.NotFound("制作单对应缺口不存在"));
        planning.updateGap(gap.release(updated.quantity(), now));
        assets.clearCreator(workspaceId, updated.stagingAssetId());
        appendEvent(updated, actorId, WorkOrderEventType.CANCELLED, reason, now);
        record(updated, actorId, AuditAction.WORK_ORDER_UPDATE, request);
        return view(updated);
    }

    /** 提交不可变稿件版本：幂等校验、校验文件归属与安全状态并记录摘要、递增提交序号并挂到制作单。 */
    @Transactional
    public DeliverableVersion submitDeliverable(
            UUID workspaceId,
            UUID workOrderId,
            UUID requestKey,
            long expectedVersion,
            String title,
            List<UUID> fileIds,
            SourceLicense sourceLicense,
            Map<String, String> evidence,
            String notes,
            Map<String, String> businessFields,
            UUID actorId,
            RequestMetadata request) {
        // 空间锁串行化稿件引用与文件归档，随后检查制作执行权限和制作单版本。
        access.require(workspaceId, actorId, WorkspacePermission.WORK_ORDER_EXECUTE, request);
        workspaces.lockQualification(workspaceId);
        WorkOrder current = locked(workspaceId, workOrderId, expectedVersion);
        var type = current.typeRule();
        if ((type == null || type.industry() == null) && businessFields != null && !businessFields.isEmpty())
            throw new IllegalArgumentException("普通制作单只能沿用原有匹配条件");
        var submittedFields = type != null && type.industry() != null
                ? type.deliveryFields(current.businessFields(), businessFields)
                : Map.<String, String>of();
        // 幂等校验：同一制作单内相同提交人幂等键重复提交时，内容一致则返回已有稿件
        DeliverableVersion existing = orders.findDeliverableByRequest(workspaceId, workOrderId, actorId, requestKey)
                .orElse(null);
        if (existing != null) {
            if (!existing.businessFields().equals(submittedFields)
                    || !sameDeliverableRequest(existing, title, fileIds, sourceLicense, evidence, notes)) {
                throw new ApplicationExceptions.Conflict("同一幂等键不能用于不同的稿件内容");
            }
            return existing;
        }
        industry.checkOrder(workspaceId, current.requirementRevisionId());
        // 校验必填的幂等键与文件列表
        if (requestKey == null || fileIds == null || fileIds.isEmpty()) {
            throw new ApplicationExceptions.BadRequest("稿件必须包含幂等键和至少一个文件");
        }
        // 校验每个文件属于暂存资产、由提交人上传且未被隔离，并记录摘要快照
        Map<UUID, String> digests = new LinkedHashMap<>();
        for (UUID fileId : fileIds) {
            AssetFile attachment = attachments
                    .find(workspaceId, current.stagingAssetId(), fileId)
                    .orElseThrow(() -> new ApplicationExceptions.NotFound("稿件文件不属于本制作单暂存资产"));
            if (!attachment.createdBy().equals(actorId)) {
                throw new ApplicationExceptions.Forbidden("只能提交本人上传的稿件文件");
            }
            if (attachment.file().lifecycleStatus() != com.contentaiops.platform.domain.file.FileLifecycleStatus.ACTIVE)
                throw new ApplicationExceptions.Conflict("已归档或物理清理的文件不能创建版本或提交稿件");
            if (Set.of(SecurityStatus.INFECTED, SecurityStatus.SCAN_FAILED)
                    .contains(attachment.file().securityStatus())) {
                throw new ApplicationExceptions.Conflict("隔离或安全检查失败的文件不能提交审核");
            }
            digests.put(fileId, attachment.file().sha256());
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        // 生成带递增提交序号的不可变稿件，并更新制作单当前稿件引用
        DeliverableVersion deliverable = DeliverableVersion.create(
                workspaceId,
                workOrderId,
                orders.nextSubmissionNumber(workspaceId, workOrderId),
                requestKey,
                title,
                fileIds,
                digests,
                sourceLicense,
                evidence,
                notes,
                current.acceptanceItems(),
                actorId,
                now);
        if (type != null && type.industry() != null) deliverable = deliverable.withFields(submittedFields);
        WorkOrder updated = current.submitted(deliverable.id(), actorId, now);
        orders.createDeliverable(deliverable);
        quality.delivery(current, deliverable, Stage.SUBMIT, actorId, request);
        orders.update(updated);
        appendEvent(
                updated,
                actorId,
                WorkOrderEventType.DELIVERABLE_SUBMITTED,
                "提交第 " + deliverable.submissionNumber() + " 版稿件",
                now);
        record(updated, actorId, AuditAction.DELIVERABLE_SUBMIT, request);
        return deliverable;
    }

    /** 独立审核当前稿件：仅受派审核人且非制作人可审，记录审核决定并驱动制作单状态流转。 */
    @Transactional
    public DeliverableReview review(
            UUID workspaceId,
            UUID workOrderId,
            UUID deliverableId,
            long expectedVersion,
            boolean approved,
            String reason,
            Map<String, ReviewCheck> checks,
            UUID actorId,
            RequestMetadata request) {
        // 校验审核权限，加锁并校验乐观锁版本
        access.require(workspaceId, actorId, WorkspacePermission.WORK_ORDER_REVIEW, request);
        workspaces.lockQualification(workspaceId);
        WorkOrder current = locked(workspaceId, workOrderId, expectedVersion);
        // 审核人必须是受派审核人且不能同时是制作人
        if (!actorId.equals(current.reviewerId()) || actorId.equals(current.assigneeId())) {
            denyReview(workspaceId, workOrderId, actorId, request);
        }
        if (approved) industry.checkOrder(workspaceId, current.requirementRevisionId());
        // 只能审核制作单当前引用的稿件版本
        if (!Objects.equals(current.currentDeliverableId(), deliverableId)) {
            throw new ApplicationExceptions.Conflict("只能审核制作单当前提交的稿件");
        }
        DeliverableVersion deliverable = orders.findDeliverable(workspaceId, workOrderId, deliverableId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound("稿件版本不存在"));
        // 稿件提交人不能审核自己的稿件
        if (actorId.equals(deliverable.submittedBy())) denyReview(workspaceId, workOrderId, actorId, request);
        OffsetDateTime now = OffsetDateTime.now(clock);
        // 记录审核决定，同步更新制作单、稿件状态并追加时间线
        DeliverableReview review =
                DeliverableReview.create(workspaceId, workOrderId, deliverable, actorId, approved, reason, checks, now);
        if (approved) quality.delivery(current, deliverable, Stage.APPROVE, actorId, request);
        WorkOrder updated = current.reviewed(approved, actorId, now);
        DeliverableVersion reviewed = deliverable.reviewed(approved);
        orders.update(updated);
        orders.updateDeliverable(reviewed);
        orders.createReview(review);
        appendEvent(
                updated,
                actorId,
                approved ? WorkOrderEventType.DELIVERABLE_APPROVED : WorkOrderEventType.DELIVERABLE_CHANGES_REQUESTED,
                approved ? "稿件逐项审核通过" : reason,
                now);
        record(updated, actorId, AuditAction.DELIVERABLE_REVIEW, request);
        return review;
    }

    /** 发布通过审核的稿件为正式资产版本：校验使用窗口与来源许可，核验文件安全和摘要，导入文件并履行缺口。 */
    @Transactional
    public WorkOrderView publish(
            UUID workspaceId, UUID workOrderId, long expectedVersion, UUID actorId, RequestMetadata request) {
        // 校验资产发布权限，并加资格锁与制作单行锁串行化发布
        // 资产发布权限独立于制作模块，禁止关闭模块后通过已知单号继续发布。
        access.require(workspaceId, actorId, WorkspacePermission.WORK_ORDER_READ, request);
        access.require(workspaceId, actorId, WorkspacePermission.ASSET_PUBLISH, request);
        workspaces.lockQualification(workspaceId);
        WorkOrder current = locked(workspaceId, workOrderId, expectedVersion);
        industry.checkOrder(workspaceId, current.requirementRevisionId());
        // 仅已审核通过且当前稿件即通过稿件的制作单允许发布
        if (current.status() != WorkOrderStatus.APPROVED
                || current.approvedDeliverableId() == null
                || !current.approvedDeliverableId().equals(current.currentDeliverableId())) {
            throw new ApplicationExceptions.Conflict("只有当前通过审核的稿件可以发布");
        }
        DeliverableVersion deliverable = orders.findDeliverable(
                        workspaceId, workOrderId, current.approvedDeliverableId())
                .orElseThrow(() -> new ApplicationExceptions.NotFound("通过稿件不存在"));
        OffsetDateTime now = OffsetDateTime.now(clock);
        // 校验使用窗口未结束，以及来源许可凭证与适用范围覆盖制作单冻结范围
        if (!current.useUntil().isAfter(now)) {
            throw new ApplicationExceptions.Conflict("使用窗口已经结束，不能发布制作稿");
        }
        SourceLicense license = deliverable.sourceLicense();
        license.requireEvidence();
        if (!license.covers(current.publicationScope())) {
            throw new ApplicationExceptions.Conflict("来源许可未覆盖制作单冻结的用途、受众、渠道、地域和完整使用窗口");
        }
        // 逐个校验稿件文件已通过安全扫描且摘要与提交快照一致
        Map<UUID, ContentFile> validatedFiles = new LinkedHashMap<>();
        for (UUID fileId : deliverable.fileIds()) {
            ContentFile file = files.findById(workspaceId, fileId)
                    .orElseThrow(() -> new ApplicationExceptions.NotFound("稿件文件不存在"));
            if (file.lifecycleStatus() != com.contentaiops.platform.domain.file.FileLifecycleStatus.ACTIVE
                    || file.securityStatus() != SecurityStatus.CLEAN) {
                throw new ApplicationExceptions.Conflict("稿件文件必须通过安全扫描后才能发布");
            }
            if (!file.sha256().equals(deliverable.fileDigests().get(fileId))) {
                throw new ApplicationExceptions.Conflict("稿件文件摘要与提交快照不一致");
            }
            validatedFiles.put(fileId, file);
        }
        // 确定发布目标资产并完成发布校验与加锁
        Asset target = publishTarget(workspaceId, current);
        VersionContent content = new VersionContent(
                deliverable.title(),
                current.typeCode(),
                Set.of("work_order_" + current.id()),
                deliverable.fileIds(),
                license,
                current.acceptanceItems(),
                current.typeRule() != null && current.typeRule().industry() != null
                        ? deliverable.businessFields()
                        : current.businessFields(),
                current.typeRule());
        quality.verifyType(workspaceId, target.id(), current.typeCode());
        // 构造正式资产版本，记录来源制作单、审核人与许可范围
        AssetVersion version = AssetVersion.publishedFromWorkOrder(
                workspaceId,
                target.id(),
                versions.nextNumber(workspaceId, target.id()),
                target.currentVersionId(),
                current.id(),
                content,
                deliverable.submittedBy(),
                current.reviewerId(),
                "通过制作单独立审核并核验许可后入库",
                current.publicationScope(),
                now);
        WorkOrder updated = current.published(version.id(), actorId, now);
        // 保存正式版本，将稿件文件标记为已导入并挂到目标资产，同时切换当前版本
        versions.create(version);
        quality.bind(version);
        quality.version(version, Stage.PUBLISH, actorId, request);
        for (ContentFile file : validatedFiles.values()) {
            files.markImported(workspaceId, file.id());
            attachments.createOrGet(AssetFile.create(workspaceId, target.id(), file, deliverable.submittedBy(), now));
        }
        versions.setCurrent(workspaceId, target.id(), version.id());
        // 锁定缺口并履行本制作单数量，随后更新制作单状态并记录事件与审计
        Gap gap = planning.lockGap(workspaceId, updated.gapId())
                .orElseThrow(() -> new ApplicationExceptions.NotFound("制作单对应缺口不存在"));
        planning.updateGap(gap.fulfill(updated.quantity(), now));
        orders.update(updated);
        appendEvent(updated, actorId, WorkOrderEventType.PUBLISHED, "生成正式资产版本 " + version.id(), now);
        record(updated, actorId, AuditAction.WORK_ORDER_PUBLISH, request);
        return view(updated);
    }

    /** 下载稿件文件内容：校验可见性、文件归属与安全扫描状态，读取成功时记录下载审计。 */
    public DownloadedFile downloadDeliverable(
            UUID workspaceId,
            UUID workOrderId,
            UUID deliverableId,
            UUID fileId,
            UUID actorId,
            RequestMetadata request) {
        var file = requireDeliverableFile(workspaceId, workOrderId, deliverableId, fileId, actorId, request);
        return DownloadedFile.open(storage, file, "文件内容暂时不可读取", () -> {
            DownloadedFile.requireSameObject(
                    file, requireDeliverableFile(workspaceId, workOrderId, deliverableId, fileId, actorId, request));
            audit.recordReadSuccess(
                    AuditContext.actor(workspaceId, actorId, request),
                    AuditAction.FILE_DOWNLOAD,
                    "DeliverableVersion",
                    deliverableId);
        });
    }

    /** 稿件文件打开前后均校验读取权限、制作单可见性及文件归属。 */
    private ContentFile requireDeliverableFile(
            UUID workspaceId,
            UUID workOrderId,
            UUID deliverableId,
            UUID fileId,
            UUID actorId,
            RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.WORK_ORDER_READ, request);
        WorkOrder order = requireOrder(workspaceId, workOrderId);
        requireVisible(context, order);
        DeliverableVersion deliverable = orders.findDeliverable(workspaceId, workOrderId, deliverableId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound("稿件版本不存在"));
        if (!deliverable.fileIds().contains(fileId)) {
            throw new ApplicationExceptions.NotFound("稿件文件不存在");
        }
        ContentFile file =
                files.findById(workspaceId, fileId).orElseThrow(() -> new ApplicationExceptions.NotFound("文件不存在"));
        // 按安全扫描状态限制下载：隔离或扫描失败禁止，扫描中暂不可下载
        FileDownloadPolicy.DELIVERY.requireClean(file);
        return file;
    }

    /** 锁定制作单并校验乐观锁版本，返回最新制作单快照。 */
    private WorkOrder locked(UUID workspaceId, UUID workOrderId, long expectedVersion) {
        orders.lockWorkOrder(workspaceId, workOrderId);
        WorkOrder current = requireOrder(workspaceId, workOrderId);
        if (current.lockVersion() != expectedVersion) {
            throw new ApplicationExceptions.Conflict("制作单已被修改，请刷新后重试");
        }
        return current;
    }

    /** 记录越权审核拒绝审计并抛出禁止访问异常。 */
    private void denyReview(UUID workspaceId, UUID workOrderId, UUID actorId, RequestMetadata request) {
        audit.recordDenied(
                AuditContext.actor(workspaceId, actorId, request),
                AuditAction.DELIVERABLE_REVIEW,
                "WorkOrder",
                workOrderId);
        throw new ApplicationExceptions.Forbidden("只能由受派且非制作人的审核人审核当前稿件");
    }

    /** 读取制作单，不存在时抛出未找到异常。 */
    private WorkOrder requireOrder(UUID workspaceId, UUID workOrderId) {
        return orders.find(workspaceId, workOrderId).orElseThrow(() -> new ApplicationExceptions.NotFound("制作单不存在"));
    }

    /** 校验制作单可见性：运营与查看者可看全部，制作人、审核人和发布者仅可看与自身关联的制作单。 */
    private void requireVisible(WorkspaceContext context, WorkOrder order) {
        WorkspaceMembership membership = context.membership();
        // 运营与查看者角色可访问全部制作单
        boolean all = membership.allOrders();
        if (all) return;
        // 制作人仅可见指派给本人的单据
        boolean producer = membership.allows(WorkspacePermission.WORK_ORDER_EXECUTE)
                && context.actorId().equals(order.assigneeId());
        // 审核人仅可见指派给本人的单据
        boolean reviewer = membership.allows(WorkspacePermission.WORK_ORDER_REVIEW)
                && context.actorId().equals(order.reviewerId());
        // 发布者可查看已通过或已发布的制作单
        boolean publisher = membership.allows(WorkspacePermission.ASSET_PUBLISH)
                && Set.of(WorkOrderStatus.APPROVED, WorkOrderStatus.PUBLISHED).contains(order.status());
        // 无任何可见关系时按不存在处理，避免泄露单据存在性
        if (!producer && !reviewer && !publisher) {
            throw new ApplicationExceptions.NotFound("制作单不存在");
        }
    }

    /** 组装单条制作单视图并补充受派成员展示名。 */
    private WorkOrderView view(WorkOrder order) {
        return view(order, displayNames(order.workspaceId(), List.of(order)));
    }

    /** 使用预先批量查询的成员展示名映射组装制作单视图。 */
    private WorkOrderView view(WorkOrder order, Map<UUID, String> displayNames) {
        String assigneeName = order.assigneeId() == null ? null : displayNames.get(order.assigneeId());
        String reviewerName = displayNames.get(order.reviewerId());
        return new WorkOrderView(order, assigneeName, reviewerName);
    }

    /** 批量查询制作单涉及制作人与审核人的展示名，避免逐条查询。 */
    private Map<UUID, String> displayNames(UUID workspaceId, List<WorkOrder> orders) {
        Set<UUID> userIds = new HashSet<>();
        for (WorkOrder order : orders) {
            if (order.assigneeId() != null) userIds.add(order.assigneeId());
            userIds.add(order.reviewerId());
        }
        return workspaces.findUserDisplayNames(workspaceId, userIds);
    }

    /** 校验审核人与制作人的成员资格、对应权限以及两者不得为同一成员的约束。 */
    private void validateMembers(UUID workspaceId, UUID assigneeId, UUID reviewerId) {
        if (reviewerId == null) throw new ApplicationExceptions.BadRequest("审核人不能为空");
        // 审核人需为激活成员且具备制作审核权限
        WorkspaceMembership reviewer = workspaces
                .findMembership(workspaceId, reviewerId)
                .filter(WorkspaceMembership::isActive)
                .orElseThrow(() -> new ApplicationExceptions.BadRequest("审核人必须是本空间有效成员"));
        if (!reviewer.allows(WorkspacePermission.WORK_ORDER_REVIEW)) {
            throw new ApplicationExceptions.BadRequest("审核人不具备制作审核权限");
        }
        if (assigneeId != null) {
            // 制作人可选，指定时需为激活成员且具备制作执行权限
            WorkspaceMembership assignee = workspaces
                    .findMembership(workspaceId, assigneeId)
                    .filter(WorkspaceMembership::isActive)
                    .orElseThrow(() -> new ApplicationExceptions.BadRequest("制作人必须是本空间有效成员"));
            if (!assignee.allows(WorkspacePermission.WORK_ORDER_EXECUTE)) {
                throw new ApplicationExceptions.BadRequest("制作人不具备制作执行权限");
            }
            // 独立审核要求制作人与审核人不能为同一成员
            if (assigneeId.equals(reviewerId)) {
                throw new ApplicationExceptions.BadRequest("制作人和审核人不能是同一成员");
            }
        }
    }

    /** 校验目标资产约束：修订路径必须指定未撤回的现有资产，其他路径不得指定目标资产。 */
    private void validateTargetAsset(UUID workspaceId, WorkOrderPath path, UUID targetAssetId) {
        if (path == WorkOrderPath.REVISE) {
            if (targetAssetId == null) throw new ApplicationExceptions.BadRequest("修订制作单必须指定目标资产");
            Asset target = assets.findById(workspaceId, targetAssetId)
                    .orElseThrow(() -> new ApplicationExceptions.NotFound("目标资产不存在"));
            // 已撤回资产不可再作为修订目标
            if (target.status() == AssetStatus.WITHDRAWN) {
                throw new ApplicationExceptions.Conflict("已撤回资产不能创建修订制作单");
            }
        } else if (targetAssetId != null) {
            throw new ApplicationExceptions.BadRequest("新制或外部补充制作单不能指定既有目标资产");
        }
    }

    /** 为制作单创建暂存资产并设置制作人创建者，修订路径使用带前缀的暂存标题。 */
    private UUID createStagingAsset(
            UUID workspaceId, String title, UUID assigneeId, WorkOrderPath path, OffsetDateTime now) {
        String stagingTitle = path == WorkOrderPath.REVISE ? stagingTitle(title) : title;
        Asset staging = assets.create(Asset.create(workspaceId, stagingTitle, now));
        if (assigneeId != null) assets.replaceCreator(workspaceId, staging.id(), assigneeId);
        return staging.id();
    }

    /** 生成修订暂存资产标题，添加固定前缀并按 512 字符上限截断。 */
    private String stagingTitle(String title) {
        String prefix = "制作暂存：";
        String normalized = title == null ? "" : title.trim();
        int max = 512 - prefix.length();
        return prefix + (normalized.length() > max ? normalized.substring(0, max) : normalized);
    }

    /** 确定发布目标资产并加锁校验：修订路径指向目标资产，其余路径指向暂存资产。 */
    private Asset publishTarget(UUID workspaceId, WorkOrder order) {
        UUID targetId = order.path() == WorkOrderPath.REVISE ? order.targetAssetId() : order.stagingAssetId();
        // 锁定目标资产后再校验状态，避免与撤回等并发操作冲突
        versions.lockAsset(workspaceId, targetId);
        Asset target = assets.findById(workspaceId, targetId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound("制作单目标资产不存在"));
        if (target.status() == AssetStatus.WITHDRAWN) {
            throw new ApplicationExceptions.Conflict("目标资产已撤回，不能发布制作稿");
        }
        return target;
    }

    /** 追加制作单时间线事件。 */
    private void appendEvent(
            WorkOrder order, UUID actorId, WorkOrderEventType eventType, String detail, OffsetDateTime now) {
        orders.appendEvent(WorkOrderEvent.create(order.workspaceId(), order.id(), actorId, eventType, detail, now));
    }

    /** 记录制作单操作成功审计。 */
    private void record(WorkOrder order, UUID actorId, AuditAction action, RequestMetadata request) {
        audit.recordSuccess(AuditContext.actor(order.workspaceId(), actorId, request), action, "WorkOrder", order.id());
    }

    /** 比较幂等重放的创建请求与已有制作单是否一致，标题、格式与截止时间归一化后比较。 */
    private boolean sameCreateRequest(
            WorkOrder existing,
            UUID gapId,
            UUID requirementRevisionId,
            WorkOrderPath path,
            String title,
            String formatSpec,
            int quantity,
            UUID assigneeId,
            UUID reviewerId,
            OffsetDateTime dueAt,
            UUID targetAssetId) {
        String normalizedTitle = title == null ? "" : title.trim();
        String normalizedFormat = formatSpec == null ? "" : formatSpec.trim();
        OffsetDateTime normalizedDue = dueAt == null ? null : dueAt.withOffsetSameInstant(ZoneOffset.UTC);
        return existing.gapId().equals(gapId)
                && existing.requirementRevisionId().equals(requirementRevisionId)
                && existing.path() == path
                && existing.title().equals(normalizedTitle)
                && existing.formatSpec().equals(normalizedFormat)
                && existing.quantity() == quantity
                && Objects.equals(existing.assigneeId(), assigneeId)
                && existing.reviewerId().equals(reviewerId)
                && Objects.equals(existing.dueAt(), normalizedDue)
                && Objects.equals(existing.targetAssetId(), targetAssetId);
    }

    /** 比较幂等重放的稿件提交请求与已有稿件是否一致，标题与备注归一化后比较。 */
    private boolean sameDeliverableRequest(
            DeliverableVersion existing,
            String title,
            List<UUID> fileIds,
            SourceLicense sourceLicense,
            Map<String, String> evidence,
            String notes) {
        String normalizedTitle = title == null ? "" : title.trim();
        String normalizedNotes = notes == null ? "" : notes.trim();
        return existing.title().equals(normalizedTitle)
                && existing.fileIds().equals(fileIds == null ? List.of() : List.copyOf(fileIds))
                && existing.sourceLicense().equals(sourceLicense)
                && existing.evidence().equals(evidence == null ? Map.of() : Map.copyOf(evidence))
                && existing.notes().equals(normalizedNotes);
    }
}
