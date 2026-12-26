package com.contentaiops.platform.infrastructure.persistence.repository;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.port.out.workorder.WorkOrderRepository;
import com.contentaiops.platform.domain.asset.SourceLicense;
import com.contentaiops.platform.domain.workorder.*;
import com.contentaiops.platform.infrastructure.mapper.WorkOrderMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.springframework.stereotype.Repository;

@Repository
public class WorkOrderRepositoryImpl implements WorkOrderRepository {
    private final WorkOrderMapper mapper;
    private final ObjectMapper json;

    public WorkOrderRepositoryImpl(WorkOrderMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json.copy().disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    @Override
    public void lockWorkOrder(UUID workspaceId, UUID workOrderId) {
        if (mapper.lockWorkOrder(workspaceId, workOrderId) == null) {
            throw new ApplicationExceptions.NotFound("制作单不存在");
        }
    }

    @Override
    public Optional<WorkOrder> find(UUID workspaceId, UUID workOrderId) {
        return Optional.ofNullable(mapper.find(workspaceId, workOrderId)).map(this::workOrder);
    }

    @Override
    public Optional<WorkOrder> findByRequest(UUID workspaceId, UUID actorId, UUID requestKey) {
        return Optional.ofNullable(mapper.findByRequest(workspaceId, actorId, requestKey))
                .map(this::workOrder);
    }

    @Override
    public List<WorkOrder> list(
            UUID workspaceId, UUID actorId, String readScope, WorkOrderStatus status, long offset, int limit) {
        return mapper
                .list(workspaceId, actorId, readScope, status == null ? null : status.name(), offset, limit)
                .stream()
                .map(this::workOrder)
                .toList();
    }

    @Override
    public void create(WorkOrder workOrder) {
        mapper.insertWorkOrder(workOrderRow(workOrder));
    }

    @Override
    public void update(WorkOrder workOrder) {
        if (mapper.updateWorkOrder(workOrderRow(workOrder)) != 1) {
            throw new ApplicationExceptions.Conflict("制作单已被其他请求修改，请刷新后重试");
        }
    }

    @Override
    public Optional<DeliverableVersion> findDeliverable(UUID workspaceId, UUID workOrderId, UUID deliverableId) {
        return Optional.ofNullable(mapper.findDeliverable(workspaceId, workOrderId, deliverableId))
                .map(this::deliverable);
    }

    @Override
    public Optional<DeliverableVersion> findDeliverableByRequest(
            UUID workspaceId, UUID workOrderId, UUID submittedBy, UUID requestKey) {
        return Optional.ofNullable(mapper.findDeliverableByRequest(workspaceId, workOrderId, submittedBy, requestKey))
                .map(this::deliverable);
    }

    @Override
    public List<DeliverableVersion> listDeliverables(UUID workspaceId, UUID workOrderId) {
        return mapper.listDeliverables(workspaceId, workOrderId).stream()
                .map(this::deliverable)
                .toList();
    }

    @Override
    public int nextSubmissionNumber(UUID workspaceId, UUID workOrderId) {
        return mapper.nextSubmissionNumber(workspaceId, workOrderId);
    }

    @Override
    public void createDeliverable(DeliverableVersion deliverable) {
        mapper.insertDeliverable(deliverableRow(deliverable));
    }

    @Override
    public void updateDeliverable(DeliverableVersion deliverable) {
        if (mapper.updateDeliverable(deliverableRow(deliverable)) != 1) {
            throw new ApplicationExceptions.Conflict("稿件审核状态已变化，请刷新后重试");
        }
    }

    @Override
    public Optional<DeliverableReview> findReview(UUID workspaceId, UUID deliverableId) {
        return Optional.ofNullable(mapper.findReview(workspaceId, deliverableId))
                .map(this::review);
    }

    @Override
    public List<DeliverableReview> listReviews(UUID workspaceId, UUID workOrderId) {
        return mapper.listReviews(workspaceId, workOrderId).stream()
                .map(this::review)
                .toList();
    }

    @Override
    public void createReview(DeliverableReview review) {
        mapper.insertReview(reviewRow(review));
    }

    @Override
    public void appendEvent(WorkOrderEvent event) {
        WorkOrderEventRow row = new WorkOrderEventRow();
        row.id = event.id();
        row.workspaceId = event.workspaceId();
        row.workOrderId = event.workOrderId();
        row.actorId = event.actorId();
        row.eventType = event.eventType().name();
        row.detail = event.detail();
        row.createdAt = event.createdAt();
        mapper.insertEvent(row);
    }

    @Override
    public List<WorkOrderEvent> listEvents(UUID workspaceId, UUID workOrderId) {
        return mapper.listEvents(workspaceId, workOrderId).stream()
                .map(row -> new WorkOrderEvent(
                        row.id,
                        row.workspaceId,
                        row.workOrderId,
                        row.actorId,
                        WorkOrderEventType.valueOf(row.eventType),
                        row.detail,
                        row.createdAt))
                .toList();
    }

    private WorkOrder workOrder(WorkOrderRow row) {
        return new WorkOrder(
                row.id,
                row.workspaceId,
                row.planId,
                row.requirementId,
                row.requirementRevisionId,
                row.coverageRunId,
                row.gapId,
                row.requestKey,
                WorkOrderPath.valueOf(row.path),
                row.title,
                row.typeCode,
                row.formatSpec,
                row.quantity,
                row.purpose,
                row.audience,
                row.channel,
                row.region,
                row.useFrom,
                row.useUntil,
                row.assigneeId,
                row.reviewerId,
                row.dueAt,
                row.requirementDeadlineAt,
                read(row.acceptanceItems, new TypeReference<List<String>>() {}),
                row.stagingAssetId,
                row.targetAssetId,
                WorkOrderStatus.valueOf(row.status),
                row.currentDeliverableId,
                row.approvedDeliverableId,
                row.publishedVersionId,
                row.rejectedReason,
                row.cancelReason,
                row.acceptedAt,
                row.submittedAt,
                row.approvedAt,
                row.publishedAt,
                row.createdBy,
                row.createdAt,
                row.updatedBy,
                row.updatedAt,
                row.lockVersion);
    }

    private WorkOrderRow workOrderRow(WorkOrder order) {
        WorkOrderRow row = new WorkOrderRow();
        row.id = order.id();
        row.workspaceId = order.workspaceId();
        row.planId = order.planId();
        row.requirementId = order.requirementId();
        row.requirementRevisionId = order.requirementRevisionId();
        row.coverageRunId = order.coverageRunId();
        row.gapId = order.gapId();
        row.requestKey = order.requestKey();
        row.path = order.path().name();
        row.title = order.title();
        row.typeCode = order.typeCode();
        row.formatSpec = order.formatSpec();
        row.quantity = order.quantity();
        row.purpose = order.purpose();
        row.audience = order.audience();
        row.channel = order.channel();
        row.region = order.region();
        row.useFrom = order.useFrom();
        row.useUntil = order.useUntil();
        row.assigneeId = order.assigneeId();
        row.reviewerId = order.reviewerId();
        row.dueAt = order.dueAt();
        row.requirementDeadlineAt = order.requirementDeadlineAt();
        row.acceptanceItems = write(order.acceptanceItems());
        row.stagingAssetId = order.stagingAssetId();
        row.targetAssetId = order.targetAssetId();
        row.status = order.status().name();
        row.currentDeliverableId = order.currentDeliverableId();
        row.approvedDeliverableId = order.approvedDeliverableId();
        row.publishedVersionId = order.publishedVersionId();
        row.rejectedReason = order.rejectedReason();
        row.cancelReason = order.cancelReason();
        row.acceptedAt = order.acceptedAt();
        row.submittedAt = order.submittedAt();
        row.approvedAt = order.approvedAt();
        row.publishedAt = order.publishedAt();
        row.createdBy = order.createdBy();
        row.createdAt = order.createdAt();
        row.updatedBy = order.updatedBy();
        row.updatedAt = order.updatedAt();
        row.lockVersion = order.lockVersion();
        return row;
    }

    private DeliverableVersion deliverable(DeliverableVersionRow row) {
        return new DeliverableVersion(
                row.id,
                row.workspaceId,
                row.workOrderId,
                row.submissionNumber,
                row.requestKey,
                row.title,
                read(row.fileIds, new TypeReference<List<UUID>>() {}),
                read(row.fileDigests, new TypeReference<Map<UUID, String>>() {}),
                read(row.sourceLicense, SourceLicense.class),
                read(row.evidence, new TypeReference<Map<String, String>>() {}),
                row.notes,
                DeliverableStatus.valueOf(row.status),
                row.submittedBy,
                row.submittedAt,
                row.lockVersion);
    }

    private DeliverableVersionRow deliverableRow(DeliverableVersion value) {
        DeliverableVersionRow row = new DeliverableVersionRow();
        row.id = value.id();
        row.workspaceId = value.workspaceId();
        row.workOrderId = value.workOrderId();
        row.submissionNumber = value.submissionNumber();
        row.requestKey = value.requestKey();
        row.title = value.title();
        row.fileIds = write(value.fileIds());
        row.fileDigests = write(value.fileDigests());
        row.sourceLicense = write(value.sourceLicense());
        row.evidence = write(value.evidence());
        row.notes = value.notes();
        row.status = value.status().name();
        row.submittedBy = value.submittedBy();
        row.submittedAt = value.submittedAt();
        row.lockVersion = value.lockVersion();
        return row;
    }

    private DeliverableReview review(DeliverableReviewRow row) {
        return new DeliverableReview(
                row.id,
                row.workspaceId,
                row.workOrderId,
                row.deliverableId,
                row.reviewerId,
                row.approved,
                row.reason,
                read(row.checks, new TypeReference<Map<String, ReviewCheck>>() {}),
                row.createdAt);
    }

    private DeliverableReviewRow reviewRow(DeliverableReview value) {
        DeliverableReviewRow row = new DeliverableReviewRow();
        row.id = value.id();
        row.workspaceId = value.workspaceId();
        row.workOrderId = value.workOrderId();
        row.deliverableId = value.deliverableId();
        row.reviewerId = value.reviewerId();
        row.approved = value.approved();
        row.reason = value.reason();
        row.checks = write(value.checks());
        row.createdAt = value.createdAt();
        return row;
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("无法保存制作单快照", exception);
        }
    }

    private <T> T read(String value, Class<T> type) {
        try {
            return json.readValue(value, type);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("无法读取制作单快照", exception);
        }
    }

    private <T> T read(String value, TypeReference<T> type) {
        try {
            return json.readValue(value, type);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("无法读取制作单快照", exception);
        }
    }
}
