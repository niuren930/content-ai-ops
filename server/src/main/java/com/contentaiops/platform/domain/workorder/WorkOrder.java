package com.contentaiops.platform.domain.workorder;

import com.contentaiops.platform.domain.asset.BusinessFields;
import com.contentaiops.platform.domain.asset.ContentTypeRule;
import com.contentaiops.platform.domain.asset.PublicationScope;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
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
        /** 派单时的业务条件，发布时写入新版本，不跟随需求后续修改。 */
        Map<String, String> businessFields,
        /** 原始需求修订所用类型定义，所有状态流转保持不变。 */
        ContentTypeRule typeRule,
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

    /** 规范化并校验制作单：冻结路径、用途范围和验收项，校验时间关系与制作人/审核人互斥。 */
    public WorkOrder {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(path, "path");
        if (path == WorkOrderPath.REUSE) throw new IllegalArgumentException("复用不创建制作单");
        title = required(title, 512, "制作单标题");
        if (typeCode == null || !typeCode.matches("[A-Za-z0-9._-]{1,64}")) {
            throw new IllegalArgumentException("资料类型编码不合法");
        }
        businessFields = BusinessFields.freeze(businessFields);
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
        // 验收项以不可变副本冻结，防止外部集合变更影响后续审核校验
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

    /** 新建制作单草稿：生成随机标识并重置派生字段，按是否已指派确定初始状态（无制作人为待分派，否则已分派）。 */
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
            Map<String, String> businessFields,
            ContentTypeRule typeRule,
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
                businessFields,
                typeRule,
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

    /** 由制作单冻结的用途、受众、渠道、地域和使用窗口构造发布范围，用于资产发布范围校验。 */
    public PublicationScope publicationScope() {
        return new PublicationScope(purpose, audience, channel, region, useFrom, useUntil);
    }

    /** 重新分派制作单；仅待分派、已分派、制作中或已退回状态可执行，无新制作人时状态回到待分派并清除退回原因。 */
    public WorkOrder assign(
            UUID nextAssignee, UUID nextReviewer, OffsetDateTime nextDueAt, UUID actorId, OffsetDateTime now) {
        // 审核中、已通过、已发布或已取消的单据不允许重新分派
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

    /** 受派制作人接单：仅已分派状态可接单，流转为制作中并记录接单时间。 */
    public WorkOrder accept(UUID actorId, OffsetDateTime now) {
        requireStatus(WorkOrderStatus.ASSIGNED);
        // 仅受派制作人本人可接单，避免越权流转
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

    /** 受派制作人拒接：仅已分派状态可拒接，清空制作人并回到待分派，记录拒接原因。 */
    public WorkOrder reject(UUID actorId, String reason, OffsetDateTime now) {
        requireStatus(WorkOrderStatus.ASSIGNED);
        // 仅受派制作人本人可拒接，且拒接必须说明原因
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

    /** 制作人提交稿件：仅制作中或已退回状态可提交，切到审核中并记录当前稿件与提交时间，清空审核通过指针。 */
    public WorkOrder submitted(UUID deliverableId, UUID actorId, OffsetDateTime now) {
        // 仅制作中或已退回状态允许提交，未接单、审核中、已通过和已关闭的状态均拦截
        if (status != WorkOrderStatus.IN_PROGRESS && status != WorkOrderStatus.CHANGES_REQUESTED) {
            throw new WorkOrderStateException("只有制作中或已退回的制作单可以提交稿件");
        }
        // 提交人必须是当前受派制作人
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

    /** 审核当前稿件：仅审核中状态可审核且审核人须为指派审核人而非制作人；通过转已通过并指向当前稿件，退回转已退回并清空通过指针。 */
    public WorkOrder reviewed(boolean approved, UUID actorId, OffsetDateTime now) {
        requireStatus(WorkOrderStatus.IN_REVIEW);
        // 审核人须为解决指派的审核人，且不能与制作人为同一成员
        if (!actorId.equals(reviewerId) || actorId.equals(assigneeId)) {
            throw new WorkOrderStateException("只有受派且非制作人的审核人可以审核");
        }
        return copy(
                assigneeId,
                reviewerId,
                dueAt,
                approved ? WorkOrderStatus.APPROVED : WorkOrderStatus.CHANGES_REQUESTED,
                currentDeliverableId,
                // 通过时绑定当前稿件为已通过稿件，退回时清空该指针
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

    /** 取消制作单：已发布或已取消的单据不可取消，必须填写取消原因并流转为已取消。 */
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

    /** 生成正式发布版本：仅已通过状态可发布，且须存在指向当前稿件的审核通过记录，同一制作单不可重复生成正式版本。 */
    public WorkOrder published(UUID versionId, UUID actorId, OffsetDateTime now) {
        requireStatus(WorkOrderStatus.APPROVED);
        // 防止审核通过后又有新稿件提交导致发布非当前通过稿件
        if (approvedDeliverableId == null || !approvedDeliverableId.equals(currentDeliverableId)) {
            throw new WorkOrderStateException("只能发布当前已审核通过的稿件");
        }
        // 正式版本具有幂等约束，禁止重复发布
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

    /** 校验制作单当前状态必须等于预期状态，否则抛出状态异常。 */
    private void requireStatus(WorkOrderStatus expected) {
        if (status != expected) throw new WorkOrderStateException("当前制作单状态不允许此操作：" + status);
    }

    /** 基于当前聚合复制新实例：保留冻结来源与审计创建信息，替换状态流转字段并递增锁版本。 */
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
        // 重建记录：冻结来源字段与创建审计信息保持不变，仅更新流转字段和更新审计信息，锁版本递增用于乐观并发控制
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
                businessFields,
                typeRule,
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

    /** 去除首尾空白并校验必填文本非空且长度不超过上限，返回规范化结果。 */
    private static String required(String value, int max, String label) {
        String normalized = value == null ? "" : value.trim();
        if (normalized.isEmpty() || normalized.length() > max) {
            throw new IllegalArgumentException(label + "不能为空且不能超过 " + max + " 个字符");
        }
        return normalized;
    }

    /** 校验时间非空并统一转换为 UTC 时区，保持同一时刻不变。 */
    private static OffsetDateTime utc(OffsetDateTime value, String label) {
        if (value == null) throw new IllegalArgumentException(label + "不能为空");
        return value.withOffsetSameInstant(ZoneOffset.UTC);
    }
}
