package com.contentaiops.platform.application.workorder;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.file.DownloadedFile;
import com.contentaiops.platform.application.pagination.*;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.application.port.out.asset.AssetVersionRepository;
import com.contentaiops.platform.application.port.out.file.AssetFileRepository;
import com.contentaiops.platform.application.port.out.file.ContentFileRepository;
import com.contentaiops.platform.application.port.out.file.FileStorage;
import com.contentaiops.platform.application.port.out.planning.PlanningRepository;
import com.contentaiops.platform.application.port.out.workorder.WorkOrderRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.application.workspace.WorkspaceContext;
import com.contentaiops.platform.domain.asset.*;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.file.*;
import com.contentaiops.platform.domain.planning.*;
import com.contentaiops.platform.domain.workorder.*;
import com.contentaiops.platform.domain.workspace.*;
import java.io.IOException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 编排制作单分派、不可变稿件提交、独立审核、取消和正式发布。 */
@Service
public class WorkOrderApplicationService {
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
            Clock clock) {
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

    @Transactional(readOnly = true)
    public PageResult<WorkOrderView> list(
            UUID workspaceId, WorkOrderStatus status, PageRequest page, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.WORK_ORDER_READ, request);
        List<WorkOrder> fetched = orders.list(
                workspaceId, actorId, readScope(context.membership()), status, page.offset(), page.fetchSize());
        PageResult<WorkOrder> pageResult = PageResult.fromFetched(fetched, page);
        Map<UUID, String> displayNames = displayNames(workspaceId, pageResult.items());
        return new PageResult<>(
                pageResult.items().stream()
                        .map(order -> view(order, displayNames))
                        .toList(),
                pageResult.page(),
                pageResult.size(),
                pageResult.hasMore());
    }

    @Transactional(readOnly = true)
    public WorkOrderDetail detail(UUID workspaceId, UUID workOrderId, UUID actorId, RequestMetadata request) {
        WorkspaceContext context = access.require(workspaceId, actorId, WorkspacePermission.WORK_ORDER_READ, request);
        WorkOrder order = requireOrder(workspaceId, workOrderId);
        requireVisible(context, order);
        return new WorkOrderDetail(
                view(order),
                orders.listDeliverables(workspaceId, workOrderId),
                orders.listReviews(workspaceId, workOrderId),
                orders.listEvents(workspaceId, workOrderId));
    }

    @Transactional(readOnly = true)
    public PageResult<WorkOrderCandidate> candidates(
            UUID workspaceId, PageRequest page, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.WORK_ORDER_CREATE, request);
        List<WorkspaceMembership> fetched =
                workspaces.findWorkOrderCandidates(workspaceId, page.offset(), page.fetchSize());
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
        access.require(workspaceId, actorId, WorkspacePermission.WORK_ORDER_CREATE, request);
        if (path == null || path == WorkOrderPath.REUSE) {
            throw new ApplicationExceptions.BadRequest("制作单路径只能是 CREATE、REVISE 或 SOURCE");
        }
        if (requestKey == null) throw new ApplicationExceptions.BadRequest("制作单幂等键不能为空");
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
        Gap snapshot =
                planning.findGap(workspaceId, gapId).orElseThrow(() -> new ApplicationExceptions.NotFound("缺口不存在"));
        planning.lockPlan(workspaceId, snapshot.planId());
        planning.lockGap(workspaceId, gapId);
        Gap gap = planning.findGap(workspaceId, gapId).orElseThrow(() -> new ApplicationExceptions.NotFound("缺口不存在"));
        PreparationPlan plan = planning.findPlan(workspaceId, snapshot.planId())
                .orElseThrow(() -> new ApplicationExceptions.NotFound("计划不存在"));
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
        RequirementSnapshot requirement = planning.findCurrentSnapshot(workspaceId, plan.id(), gap.requirementId())
                .orElseThrow(() -> new ApplicationExceptions.NotFound("缺口对应需求不存在"));
        if (requirement.requirement().status() != RequirementStatus.ACTIVE
                || !requirement.revision().required()
                || !requirement.revision().id().equals(requirementRevisionId)) {
            throw new ApplicationExceptions.Conflict("缺口所依据的需求已失效，请重新计算覆盖");
        }
        validateTargetAsset(workspaceId, path, targetAssetId);
        validateMembers(workspaceId, assigneeId, reviewerId);
        OffsetDateTime now = OffsetDateTime.now(clock);
        OffsetDateTime normalizedDue = dueAt == null ? null : dueAt.withOffsetSameInstant(ZoneOffset.UTC);
        if (normalizedDue == null || !normalizedDue.isAfter(now) || normalizedDue.isAfter(plan.useFrom())) {
            throw new ApplicationExceptions.BadRequest("交付截止时间必须晚于当前时间且不得晚于使用窗口开始时间");
        }
        if (normalizedDue.isAfter(requirement.revision().deadlineAt())) {
            throw new ApplicationExceptions.BadRequest("交付截止时间不得晚于需求修订的截止时间");
        }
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
        Gap reserved = gap.reserve(quantity, now);
        planning.updateGap(reserved);
        orders.create(order);
        appendEvent(order, actorId, WorkOrderEventType.CREATED, "从缺口创建制作单", now);
        record(order, actorId, AuditAction.WORK_ORDER_CREATE, request);
        return view(order);
    }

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
        access.require(workspaceId, actorId, WorkspacePermission.WORK_ORDER_MANAGE, request);
        WorkOrder current = locked(workspaceId, workOrderId, expectedVersion);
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

    @Transactional
    public WorkOrderView accept(
            UUID workspaceId, UUID workOrderId, long expectedVersion, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.WORK_ORDER_EXECUTE, request);
        WorkOrder current = locked(workspaceId, workOrderId, expectedVersion);
        OffsetDateTime now = OffsetDateTime.now(clock);
        WorkOrder updated = current.accept(actorId, now);
        orders.update(updated);
        assets.replaceCreator(workspaceId, updated.stagingAssetId(), actorId);
        appendEvent(updated, actorId, WorkOrderEventType.ACCEPTED, "制作人接单并将开始制作", now);
        record(updated, actorId, AuditAction.WORK_ORDER_UPDATE, request);
        return view(updated);
    }

    @Transactional
    public WorkOrderView reject(
            UUID workspaceId,
            UUID workOrderId,
            long expectedVersion,
            String reason,
            UUID actorId,
            RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.WORK_ORDER_EXECUTE, request);
        WorkOrder current = locked(workspaceId, workOrderId, expectedVersion);
        OffsetDateTime now = OffsetDateTime.now(clock);
        WorkOrder updated = current.reject(actorId, reason, now);
        orders.update(updated);
        assets.clearCreator(workspaceId, updated.stagingAssetId());
        appendEvent(updated, actorId, WorkOrderEventType.REJECTED, reason, now);
        record(updated, actorId, AuditAction.WORK_ORDER_UPDATE, request);
        return view(updated);
    }

    @Transactional
    public WorkOrderView cancel(
            UUID workspaceId,
            UUID workOrderId,
            long expectedVersion,
            String reason,
            UUID actorId,
            RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.WORK_ORDER_MANAGE, request);
        WorkOrder current = locked(workspaceId, workOrderId, expectedVersion);
        OffsetDateTime now = OffsetDateTime.now(clock);
        WorkOrder updated = current.cancel(reason, actorId, now);
        orders.update(updated);
        Gap gap = planning.lockGap(workspaceId, updated.gapId())
                .orElseThrow(() -> new ApplicationExceptions.NotFound("制作单对应缺口不存在"));
        planning.updateGap(gap.release(updated.quantity(), now));
        assets.clearCreator(workspaceId, updated.stagingAssetId());
        appendEvent(updated, actorId, WorkOrderEventType.CANCELLED, reason, now);
        record(updated, actorId, AuditAction.WORK_ORDER_UPDATE, request);
        return view(updated);
    }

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
            UUID actorId,
            RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.WORK_ORDER_EXECUTE, request);
        WorkOrder current = locked(workspaceId, workOrderId, expectedVersion);
        DeliverableVersion existing = orders.findDeliverableByRequest(workspaceId, workOrderId, actorId, requestKey)
                .orElse(null);
        if (existing != null) {
            if (!sameDeliverableRequest(existing, title, fileIds, sourceLicense, evidence, notes)) {
                throw new ApplicationExceptions.Conflict("同一幂等键不能用于不同的稿件内容");
            }
            return existing;
        }
        if (requestKey == null || fileIds == null || fileIds.isEmpty()) {
            throw new ApplicationExceptions.BadRequest("稿件必须包含幂等键和至少一个文件");
        }
        Map<UUID, String> digests = new LinkedHashMap<>();
        for (UUID fileId : fileIds) {
            AssetFile attachment = attachments
                    .find(workspaceId, current.stagingAssetId(), fileId)
                    .orElseThrow(() -> new ApplicationExceptions.NotFound("稿件文件不属于本制作单暂存资产"));
            if (!attachment.createdBy().equals(actorId)) {
                throw new ApplicationExceptions.Forbidden("只能提交本人上传的稿件文件");
            }
            if (Set.of(SecurityStatus.INFECTED, SecurityStatus.SCAN_FAILED)
                    .contains(attachment.file().securityStatus())) {
                throw new ApplicationExceptions.Conflict("隔离或安全检查失败的文件不能提交审核");
            }
            digests.put(fileId, attachment.file().sha256());
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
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
        WorkOrder updated = current.submitted(deliverable.id(), actorId, now);
        orders.createDeliverable(deliverable);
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
        access.require(workspaceId, actorId, WorkspacePermission.WORK_ORDER_REVIEW, request);
        WorkOrder current = locked(workspaceId, workOrderId, expectedVersion);
        if (!actorId.equals(current.reviewerId()) || actorId.equals(current.assigneeId())) {
            denyReview(workspaceId, workOrderId, actorId, request);
        }
        if (!Objects.equals(current.currentDeliverableId(), deliverableId)) {
            throw new ApplicationExceptions.Conflict("只能审核制作单当前提交的稿件");
        }
        DeliverableVersion deliverable = orders.findDeliverable(workspaceId, workOrderId, deliverableId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound("稿件版本不存在"));
        if (actorId.equals(deliverable.submittedBy())) denyReview(workspaceId, workOrderId, actorId, request);
        OffsetDateTime now = OffsetDateTime.now(clock);
        DeliverableReview review =
                DeliverableReview.create(workspaceId, workOrderId, deliverable, actorId, approved, reason, checks, now);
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

    @Transactional
    public WorkOrderView publish(
            UUID workspaceId, UUID workOrderId, long expectedVersion, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.ASSET_PUBLISH, request);
        workspaces.lockQualification(workspaceId);
        WorkOrder current = locked(workspaceId, workOrderId, expectedVersion);
        if (current.status() != WorkOrderStatus.APPROVED
                || current.approvedDeliverableId() == null
                || !current.approvedDeliverableId().equals(current.currentDeliverableId())) {
            throw new ApplicationExceptions.Conflict("只有当前通过审核的稿件可以发布");
        }
        DeliverableVersion deliverable = orders.findDeliverable(
                        workspaceId, workOrderId, current.approvedDeliverableId())
                .orElseThrow(() -> new ApplicationExceptions.NotFound("通过稿件不存在"));
        OffsetDateTime now = OffsetDateTime.now(clock);
        if (!current.useUntil().isAfter(now)) {
            throw new ApplicationExceptions.Conflict("使用窗口已经结束，不能发布制作稿");
        }
        SourceLicense license = deliverable.sourceLicense();
        license.requireEvidence();
        if (!license.covers(current.publicationScope())) {
            throw new ApplicationExceptions.Conflict("来源许可未覆盖制作单冻结的用途、受众、渠道、地域和完整使用窗口");
        }
        Map<UUID, ContentFile> validatedFiles = new LinkedHashMap<>();
        for (UUID fileId : deliverable.fileIds()) {
            ContentFile file = files.findById(workspaceId, fileId)
                    .orElseThrow(() -> new ApplicationExceptions.NotFound("稿件文件不存在"));
            if (file.securityStatus() != SecurityStatus.CLEAN) {
                throw new ApplicationExceptions.Conflict("稿件文件必须通过安全扫描后才能发布");
            }
            if (!file.sha256().equals(deliverable.fileDigests().get(fileId))) {
                throw new ApplicationExceptions.Conflict("稿件文件摘要与提交快照不一致");
            }
            validatedFiles.put(fileId, file);
        }
        Asset target = publishTarget(workspaceId, current);
        VersionContent content = new VersionContent(
                deliverable.title(),
                current.typeCode(),
                Set.of("work_order_" + current.id()),
                deliverable.fileIds(),
                license,
                current.acceptanceItems());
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
        versions.create(version);
        for (ContentFile file : validatedFiles.values()) {
            files.markImported(workspaceId, file.id());
            attachments.createOrGet(AssetFile.create(workspaceId, target.id(), file, deliverable.submittedBy(), now));
        }
        versions.setCurrent(workspaceId, target.id(), version.id());
        Gap gap = planning.lockGap(workspaceId, updated.gapId())
                .orElseThrow(() -> new ApplicationExceptions.NotFound("制作单对应缺口不存在"));
        planning.updateGap(gap.fulfill(updated.quantity(), now));
        orders.update(updated);
        appendEvent(updated, actorId, WorkOrderEventType.PUBLISHED, "生成正式资产版本 " + version.id(), now);
        record(updated, actorId, AuditAction.WORK_ORDER_PUBLISH, request);
        return view(updated);
    }

    @Transactional(readOnly = true)
    public DownloadedFile downloadDeliverable(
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
        if (file.securityStatus() == SecurityStatus.INFECTED) {
            throw new ApplicationExceptions.Forbidden("隔离文件不能下载");
        }
        if (file.securityStatus() == SecurityStatus.SCAN_FAILED) {
            throw new ApplicationExceptions.Forbidden("安全检查失败的文件不能下载");
        }
        if (file.securityStatus() != SecurityStatus.CLEAN) {
            throw new ApplicationExceptions.Conflict("文件仍在安全扫描中");
        }
        try {
            var stream = storage.open(file.objectKey());
            audit.recordReadSuccess(
                    AuditContext.actor(workspaceId, actorId, request),
                    AuditAction.FILE_DOWNLOAD,
                    "DeliverableVersion",
                    deliverableId);
            return new DownloadedFile(file, stream);
        } catch (IOException exception) {
            throw new ApplicationExceptions.StorageFailure("文件内容暂时不可读取", exception);
        }
    }

    private WorkOrder locked(UUID workspaceId, UUID workOrderId, long expectedVersion) {
        orders.lockWorkOrder(workspaceId, workOrderId);
        WorkOrder current = requireOrder(workspaceId, workOrderId);
        if (current.lockVersion() != expectedVersion) {
            throw new ApplicationExceptions.Conflict("制作单已被修改，请刷新后重试");
        }
        return current;
    }

    private void denyReview(UUID workspaceId, UUID workOrderId, UUID actorId, RequestMetadata request) {
        audit.recordDenied(
                AuditContext.actor(workspaceId, actorId, request),
                AuditAction.DELIVERABLE_REVIEW,
                "WorkOrder",
                workOrderId);
        throw new ApplicationExceptions.Forbidden("只能由受派且非制作人的审核人审核当前稿件");
    }

    private WorkOrder requireOrder(UUID workspaceId, UUID workOrderId) {
        return orders.find(workspaceId, workOrderId).orElseThrow(() -> new ApplicationExceptions.NotFound("制作单不存在"));
    }

    private void requireVisible(WorkspaceContext context, WorkOrder order) {
        WorkspaceMembership membership = context.membership();
        boolean all = membership.roles().contains(WorkspaceRole.OPERATOR)
                || membership.roles().contains(WorkspaceRole.VIEWER);
        if (all) return;
        boolean producer = membership.allows(WorkspacePermission.WORK_ORDER_EXECUTE)
                && context.actorId().equals(order.assigneeId());
        boolean reviewer = membership.allows(WorkspacePermission.WORK_ORDER_REVIEW)
                && context.actorId().equals(order.reviewerId());
        boolean publisher = membership.allows(WorkspacePermission.ASSET_PUBLISH)
                && Set.of(WorkOrderStatus.APPROVED, WorkOrderStatus.PUBLISHED).contains(order.status());
        if (!producer && !reviewer && !publisher) {
            throw new ApplicationExceptions.NotFound("制作单不存在");
        }
    }

    private String readScope(WorkspaceMembership membership) {
        if (membership.roles().contains(WorkspaceRole.OPERATOR)
                || membership.roles().contains(WorkspaceRole.VIEWER)) {
            return "ALL";
        }
        List<String> scopes = new ArrayList<>();
        if (membership.allows(WorkspacePermission.WORK_ORDER_EXECUTE)) scopes.add("ASSIGNEE");
        if (membership.allows(WorkspacePermission.WORK_ORDER_REVIEW)) scopes.add("REVIEWER");
        if (membership.allows(WorkspacePermission.ASSET_PUBLISH)) scopes.add("PUBLISHER");
        return String.join(",", scopes);
    }

    private WorkOrderView view(WorkOrder order) {
        return view(order, displayNames(order.workspaceId(), List.of(order)));
    }

    private WorkOrderView view(WorkOrder order, Map<UUID, String> displayNames) {
        String assigneeName = order.assigneeId() == null ? null : displayNames.get(order.assigneeId());
        String reviewerName = displayNames.get(order.reviewerId());
        return new WorkOrderView(order, assigneeName, reviewerName);
    }

    private Map<UUID, String> displayNames(UUID workspaceId, List<WorkOrder> orders) {
        Set<UUID> userIds = new HashSet<>();
        for (WorkOrder order : orders) {
            if (order.assigneeId() != null) userIds.add(order.assigneeId());
            userIds.add(order.reviewerId());
        }
        return workspaces.findUserDisplayNames(workspaceId, userIds);
    }

    private void validateMembers(UUID workspaceId, UUID assigneeId, UUID reviewerId) {
        if (reviewerId == null) throw new ApplicationExceptions.BadRequest("审核人不能为空");
        WorkspaceMembership reviewer = workspaces
                .findMembership(workspaceId, reviewerId)
                .filter(WorkspaceMembership::isActive)
                .orElseThrow(() -> new ApplicationExceptions.BadRequest("审核人必须是本空间有效成员"));
        if (!reviewer.allows(WorkspacePermission.WORK_ORDER_REVIEW)) {
            throw new ApplicationExceptions.BadRequest("审核人不具备制作审核权限");
        }
        if (assigneeId != null) {
            WorkspaceMembership assignee = workspaces
                    .findMembership(workspaceId, assigneeId)
                    .filter(WorkspaceMembership::isActive)
                    .orElseThrow(() -> new ApplicationExceptions.BadRequest("制作人必须是本空间有效成员"));
            if (!assignee.allows(WorkspacePermission.WORK_ORDER_EXECUTE)) {
                throw new ApplicationExceptions.BadRequest("制作人不具备制作执行权限");
            }
            if (assigneeId.equals(reviewerId)) {
                throw new ApplicationExceptions.BadRequest("制作人和审核人不能是同一成员");
            }
        }
    }

    private void validateTargetAsset(UUID workspaceId, WorkOrderPath path, UUID targetAssetId) {
        if (path == WorkOrderPath.REVISE) {
            if (targetAssetId == null) throw new ApplicationExceptions.BadRequest("修订制作单必须指定目标资产");
            Asset target = assets.findById(workspaceId, targetAssetId)
                    .orElseThrow(() -> new ApplicationExceptions.NotFound("目标资产不存在"));
            if (target.status() == AssetStatus.WITHDRAWN) {
                throw new ApplicationExceptions.Conflict("已撤回资产不能创建修订制作单");
            }
        } else if (targetAssetId != null) {
            throw new ApplicationExceptions.BadRequest("新制或外部补充制作单不能指定既有目标资产");
        }
    }

    private UUID createStagingAsset(
            UUID workspaceId, String title, UUID assigneeId, WorkOrderPath path, OffsetDateTime now) {
        String stagingTitle = path == WorkOrderPath.REVISE ? stagingTitle(title) : title;
        Asset staging = assets.create(Asset.create(workspaceId, stagingTitle, now));
        if (assigneeId != null) assets.replaceCreator(workspaceId, staging.id(), assigneeId);
        return staging.id();
    }

    private String stagingTitle(String title) {
        String prefix = "制作暂存：";
        String normalized = title == null ? "" : title.trim();
        int max = 512 - prefix.length();
        return prefix + (normalized.length() > max ? normalized.substring(0, max) : normalized);
    }

    private Asset publishTarget(UUID workspaceId, WorkOrder order) {
        UUID targetId = order.path() == WorkOrderPath.REVISE ? order.targetAssetId() : order.stagingAssetId();
        versions.lockAsset(workspaceId, targetId);
        Asset target = assets.findById(workspaceId, targetId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound("制作单目标资产不存在"));
        if (target.status() == AssetStatus.WITHDRAWN) {
            throw new ApplicationExceptions.Conflict("目标资产已撤回，不能发布制作稿");
        }
        return target;
    }

    private void appendEvent(
            WorkOrder order, UUID actorId, WorkOrderEventType eventType, String detail, OffsetDateTime now) {
        orders.appendEvent(WorkOrderEvent.create(order.workspaceId(), order.id(), actorId, eventType, detail, now));
    }

    private void record(WorkOrder order, UUID actorId, AuditAction action, RequestMetadata request) {
        audit.recordSuccess(AuditContext.actor(order.workspaceId(), actorId, request), action, "WorkOrder", order.id());
    }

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
