package com.contentaiops.platform.domain.workorder;

import com.contentaiops.platform.domain.asset.PublicationScope;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** 制作单聚合，冻结来源快照并协调分派、稿件审核、取消与正式发布。 */
public record WorkOrder(
        UUID id,
        UUID workspaceId,
        UUID planId,
        UUID requirementId,
        UUID requirementRevisionId,
        UUID coverageRunId,
        UUID gapId,
        UUID requestKey,
        WorkOrderPath path,
        String title,
        String typeCode,
        String formatSpec,
        int quantity,
        String purpose,
        String audience,
        String channel,
        String region,
        OffsetDateTime useFrom,
        OffsetDateTime useUntil,
        UUID assigneeId,
        UUID reviewerId,
        OffsetDateTime dueAt,
        OffsetDateTime requirementDeadlineAt,
        List<String> acceptanceItems,
        UUID stagingAssetId,
        UUID targetAssetId,
        WorkOrderStatus status,
        UUID currentDeliverableId,
        UUID approvedDeliverableId,
        UUID publishedVersionId,
        String rejectedReason,
        String cancelReason,
        OffsetDateTime acceptedAt,
        OffsetDateTime submittedAt,
        OffsetDateTime approvedAt,
        OffsetDateTime publishedAt,
        UUID createdBy,
        OffsetDateTime createdAt,
        UUID updatedBy,
        OffsetDateTime updatedAt,
        long lockVersion) {

    public WorkOrder {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(path, "path");
        if (path == WorkOrderPath.REUSE) throw new IllegalArgumentException("复用不创建制作单");
        title = required(title, 512, "制作单标题");
        if (typeCode == null || !typeCode.matches("[A-Za-z0-9._-]{1,64}")) {
            throw new IllegalArgumentException("资料类型编码不合法");
        }
        formatSpec = required(formatSpec, 1000, "交付格式");
        if (quantity != 1) throw new IllegalArgumentException("首期每张制作单固定为 1 份，多份需求须拆成多张制作单");
        purpose = required(purpose, 32, "用途").toUpperCase(java.util.Locale.ROOT);
        audience = required(audience, 160, "受众");
        channel = required(channel, 160, "渠道");
        region = required(region, 160, "地域");
        useFrom = utc(useFrom, "使用开始时间");
        useUntil = utc(useUntil, "使用结束时间");
        dueAt = utc(dueAt, "交付截止时间");
        requirementDeadlineAt = utc(requirementDeadlineAt, "需求截止时间");
        if (dueAt.isAfter(requirementDeadlineAt)) {
            throw new IllegalArgumentException("交付截止时间不得晚于需求截止时间");
        }
        if (!useFrom.isBefore(useUntil)) throw new IllegalArgumentException("使用结束时间必须晚于开始时间");
        new PublicationScope(purpose, audience, channel, region, useFrom, useUntil);
        Objects.requireNonNull(reviewerId, "reviewerId");
        if (assigneeId != null && assigneeId.equals(reviewerId)) {
            throw new IllegalArgumentException("制作人和审核人不能是同一成员");
        }
        acceptanceItems = List.copyOf(acceptanceItems);
        if (acceptanceItems.isEmpty()) throw new IllegalArgumentException("制作单至少需要一项验收项");
        Objects.requireNonNull(stagingAssetId, "stagingAssetId");
        if (path == WorkOrderPath.REVISE && targetAssetId == null) {
            throw new IllegalArgumentException("修订路径必须指定目标资产");
        }
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdBy, "createdBy");
        createdAt = utc(createdAt, "创建时间");
        Objects.requireNonNull(updatedBy, "updatedBy");
        updatedAt = utc(updatedAt, "更新时间");
        if (lockVersion < 0) throw new IllegalArgumentException("锁版本不能为负");
    }

    public static WorkOrder create(
            UUID workspaceId,
            UUID planId,
            UUID requirementId,
            UUID requirementRevisionId,
            UUID coverageRunId,
            UUID gapId,
            UUID requestKey,
            WorkOrderPath path,
            String title,
            String typeCode,
            String formatSpec,
            int quantity,
            String purpose,
            String audience,
            String channel,
            String region,
            OffsetDateTime useFrom,
            OffsetDateTime useUntil,
            UUID assigneeId,
            UUID reviewerId,
            OffsetDateTime dueAt,
            OffsetDateTime requirementDeadlineAt,
            List<String> acceptanceItems,
            UUID stagingAssetId,
            UUID targetAssetId,
            UUID actorId,
            OffsetDateTime now) {
        return new WorkOrder(
                UUID.randomUUID(),
                workspaceId,
                planId,
                requirementId,
                requirementRevisionId,
                coverageRunId,
                gapId,
                requestKey,
                path,
                title,
                typeCode,
                formatSpec,
                quantity,
                purpose,
                audience,
                channel,
                region,
                useFrom,
                useUntil,
                assigneeId,
                reviewerId,
                dueAt,
                requirementDeadlineAt,
                acceptanceItems,
                stagingAssetId,
                targetAssetId,
                assigneeId == null ? WorkOrderStatus.UNASSIGNED : WorkOrderStatus.ASSIGNED,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                actorId,
                now,
                actorId,
                now,
                0L);
    }

    public PublicationScope publicationScope() {
        return new PublicationScope(purpose, audience, channel, region, useFrom, useUntil);
    }

    public WorkOrder assign(
            UUID nextAssignee, UUID nextReviewer, OffsetDateTime nextDueAt, UUID actorId, OffsetDateTime now) {
        if (!List.of(
                        WorkOrderStatus.UNASSIGNED,
                        WorkOrderStatus.ASSIGNED,
                        WorkOrderStatus.IN_PROGRESS,
                        WorkOrderStatus.CHANGES_REQUESTED)
                .contains(status)) {
            throw new WorkOrderStateException("当前状态不能重新分派");
        }
        return copy(
                nextAssignee,
                nextReviewer,
                nextDueAt,
                nextAssignee == null ? WorkOrderStatus.UNASSIGNED : WorkOrderStatus.ASSIGNED,
                currentDeliverableId,
                approvedDeliverableId,
                publishedVersionId,
                null,
                cancelReason,
                null,
                submittedAt,
                approvedAt,
                publishedAt,
                actorId,
                now);
    }

    public WorkOrder accept(UUID actorId, OffsetDateTime now) {
        requireStatus(WorkOrderStatus.ASSIGNED);
        if (!actorId.equals(assigneeId)) throw new WorkOrderStateException("只有受派制作人可以接单");
        return copy(
                assigneeId,
                reviewerId,
                dueAt,
                WorkOrderStatus.IN_PROGRESS,
                currentDeliverableId,
                approvedDeliverableId,
                publishedVersionId,
                rejectedReason,
                cancelReason,
                now,
                submittedAt,
                approvedAt,
                publishedAt,
                actorId,
                now);
    }

    public WorkOrder reject(UUID actorId, String reason, OffsetDateTime now) {
        requireStatus(WorkOrderStatus.ASSIGNED);
        if (!actorId.equals(assigneeId)) throw new WorkOrderStateException("只有受派制作人可以拒接");
        String normalized = required(reason, 1000, "拒接原因");
        return copy(
                null,
                reviewerId,
                dueAt,
                WorkOrderStatus.UNASSIGNED,
                currentDeliverableId,
                approvedDeliverableId,
                publishedVersionId,
                normalized,
                cancelReason,
                null,
                submittedAt,
                approvedAt,
                publishedAt,
                actorId,
                now);
    }

    public WorkOrder submitted(UUID deliverableId, UUID actorId, OffsetDateTime now) {
        if (status != WorkOrderStatus.IN_PROGRESS && status != WorkOrderStatus.CHANGES_REQUESTED) {
            throw new WorkOrderStateException("只有制作中或已退回的制作单可以提交稿件");
        }
        if (!actorId.equals(assigneeId)) throw new WorkOrderStateException("只有受派制作人可以提交稿件");
        return copy(
                assigneeId,
                reviewerId,
                dueAt,
                WorkOrderStatus.IN_REVIEW,
                deliverableId,
                null,
                publishedVersionId,
                rejectedReason,
                cancelReason,
                acceptedAt,
                now,
                approvedAt,
                publishedAt,
                actorId,
                now);
    }

    public WorkOrder reviewed(boolean approved, UUID actorId, OffsetDateTime now) {
        requireStatus(WorkOrderStatus.IN_REVIEW);
        if (!actorId.equals(reviewerId) || actorId.equals(assigneeId)) {
            throw new WorkOrderStateException("只有受派且非制作人的审核人可以审核");
        }
        return copy(
                assigneeId,
                reviewerId,
                dueAt,
                approved ? WorkOrderStatus.APPROVED : WorkOrderStatus.CHANGES_REQUESTED,
                currentDeliverableId,
                approved ? currentDeliverableId : null,
                publishedVersionId,
                rejectedReason,
                cancelReason,
                acceptedAt,
                submittedAt,
                approved ? now : approvedAt,
                publishedAt,
                actorId,
                now);
    }

    public WorkOrder cancel(String reason, UUID actorId, OffsetDateTime now) {
        if (status == WorkOrderStatus.PUBLISHED || status == WorkOrderStatus.CANCELLED) {
            throw new WorkOrderStateException("已发布或已取消的制作单不能取消");
        }
        String normalized = required(reason, 1000, "取消原因");
        return copy(
                assigneeId,
                reviewerId,
                dueAt,
                WorkOrderStatus.CANCELLED,
                currentDeliverableId,
                approvedDeliverableId,
                publishedVersionId,
                rejectedReason,
                normalized,
                acceptedAt,
                submittedAt,
                approvedAt,
                publishedAt,
                actorId,
                now);
    }

    public WorkOrder published(UUID versionId, UUID actorId, OffsetDateTime now) {
        requireStatus(WorkOrderStatus.APPROVED);
        if (approvedDeliverableId == null || !approvedDeliverableId.equals(currentDeliverableId)) {
            throw new WorkOrderStateException("只能发布当前已审核通过的稿件");
        }
        if (publishedVersionId != null) throw new WorkOrderStateException("制作单已生成正式版本");
        return copy(
                assigneeId,
                reviewerId,
                dueAt,
                WorkOrderStatus.PUBLISHED,
                currentDeliverableId,
                approvedDeliverableId,
                versionId,
                rejectedReason,
                cancelReason,
                acceptedAt,
                submittedAt,
                approvedAt,
                now,
                actorId,
                now);
    }

    private void requireStatus(WorkOrderStatus expected) {
        if (status != expected) throw new WorkOrderStateException("当前制作单状态不允许此操作：" + status);
    }

    private WorkOrder copy(
            UUID nextAssignee,
            UUID nextReviewer,
            OffsetDateTime nextDueAt,
            WorkOrderStatus nextStatus,
            UUID nextCurrentDeliverable,
            UUID nextApprovedDeliverable,
            UUID nextPublishedVersion,
            String nextRejectedReason,
            String nextCancelReason,
            OffsetDateTime nextAcceptedAt,
            OffsetDateTime nextSubmittedAt,
            OffsetDateTime nextApprovedAt,
            OffsetDateTime nextPublishedAt,
            UUID actorId,
            OffsetDateTime now) {
        return new WorkOrder(
                id,
                workspaceId,
                planId,
                requirementId,
                requirementRevisionId,
                coverageRunId,
                gapId,
                requestKey,
                path,
                title,
                typeCode,
                formatSpec,
                quantity,
                purpose,
                audience,
                channel,
                region,
                useFrom,
                useUntil,
                nextAssignee,
                nextReviewer,
                nextDueAt,
                requirementDeadlineAt,
                acceptanceItems,
                stagingAssetId,
                targetAssetId,
                nextStatus,
                nextCurrentDeliverable,
                nextApprovedDeliverable,
                nextPublishedVersion,
                nextRejectedReason,
                nextCancelReason,
                nextAcceptedAt,
                nextSubmittedAt,
                nextApprovedAt,
                nextPublishedAt,
                createdBy,
                createdAt,
                actorId,
                now,
                lockVersion + 1);
    }

    private static String required(String value, int max, String label) {
        String normalized = value == null ? "" : value.trim();
        if (normalized.isEmpty() || normalized.length() > max) {
            throw new IllegalArgumentException(label + "不能为空且不能超过 " + max + " 个字符");
        }
        return normalized;
    }

    private static OffsetDateTime utc(OffsetDateTime value, String label) {
        if (value == null) throw new IllegalArgumentException(label + "不能为空");
        return value.withOffsetSameInstant(ZoneOffset.UTC);
    }
}
