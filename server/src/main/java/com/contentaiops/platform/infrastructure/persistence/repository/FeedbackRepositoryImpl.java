package com.contentaiops.platform.infrastructure.persistence.repository;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.port.out.feedback.FeedbackRepository;
import com.contentaiops.platform.domain.feedback.Feedback;
import com.contentaiops.platform.domain.feedback.FeedbackAction;
import com.contentaiops.platform.domain.feedback.FeedbackActionType;
import com.contentaiops.platform.domain.feedback.FeedbackEvent;
import com.contentaiops.platform.domain.feedback.FeedbackEventType;
import com.contentaiops.platform.domain.feedback.FeedbackStatus;
import com.contentaiops.platform.infrastructure.mapper.FeedbackMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.FeedbackRows;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

/** D4 反馈、行动和时间线持久化适配器。 */
@Repository
public class FeedbackRepositoryImpl implements FeedbackRepository {
    private final FeedbackMapper mapper;

    public FeedbackRepositoryImpl(FeedbackMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public Optional<Feedback> find(UUID workspaceId, UUID feedbackId) {
        return Optional.ofNullable(mapper.find(workspaceId, feedbackId)).map(this::feedback);
    }

    @Override
    public Optional<Feedback> findByRequest(UUID workspaceId, UUID reporterId, UUID requestKey) {
        return Optional.ofNullable(mapper.findByRequest(workspaceId, reporterId, requestKey))
                .map(this::feedback);
    }

    @Override
    public List<Feedback> list(UUID workspaceId, UUID reporterId, FeedbackStatus status, long offset, int limit) {
        return mapper.list(workspaceId, reporterId, status == null ? null : status.name(), offset, limit).stream()
                .map(this::feedback)
                .toList();
    }

    @Override
    public void create(Feedback feedback) {
        mapper.insert(feedbackRow(feedback));
    }

    @Override
    public Feedback update(Feedback feedback) {
        if (mapper.update(feedbackRow(feedback)) != 1) {
            throw new ApplicationExceptions.Conflict("反馈已被其他请求修改，请刷新后重试");
        }
        return feedback;
    }

    @Override
    public void createAction(FeedbackAction action) {
        FeedbackRows.FeedbackActionRow row = new FeedbackRows.FeedbackActionRow();
        row.id = action.id();
        row.workspaceId = action.workspaceId();
        row.feedbackId = action.feedbackId();
        row.actionType = action.actionType().name();
        row.summary = action.summary();
        row.targetAssetId = action.targetAssetId();
        row.planId = action.planId();
        row.requirementId = action.requirementId();
        row.createdBy = action.createdBy();
        row.createdAt = action.createdAt();
        mapper.insertAction(row);
    }

    @Override
    public List<FeedbackAction> listActions(UUID workspaceId, UUID feedbackId) {
        return mapper.listActions(workspaceId, feedbackId).stream()
                .map(row -> new FeedbackAction(
                        row.id,
                        row.workspaceId,
                        row.feedbackId,
                        FeedbackActionType.valueOf(row.actionType),
                        row.summary,
                        row.targetAssetId,
                        row.planId,
                        row.requirementId,
                        row.createdBy,
                        row.createdAt))
                .toList();
    }

    @Override
    public void appendEvent(FeedbackEvent event) {
        FeedbackRows.FeedbackEventRow row = new FeedbackRows.FeedbackEventRow();
        row.id = event.id();
        row.workspaceId = event.workspaceId();
        row.feedbackId = event.feedbackId();
        row.actorId = event.actorId();
        row.eventType = event.eventType().name();
        row.detail = event.detail();
        row.createdAt = event.createdAt();
        mapper.appendEvent(row);
    }

    @Override
    public List<FeedbackEvent> listEvents(UUID workspaceId, UUID feedbackId) {
        return mapper.listEvents(workspaceId, feedbackId).stream()
                .map(row -> new FeedbackEvent(
                        row.id,
                        row.workspaceId,
                        row.feedbackId,
                        row.actorId,
                        FeedbackEventType.valueOf(row.eventType),
                        row.detail,
                        row.createdAt))
                .toList();
    }

    private Feedback feedback(FeedbackRows.FeedbackRow row) {
        return new Feedback(
                row.id,
                row.workspaceId,
                row.assetId,
                row.assetVersionId,
                row.releaseId,
                row.claimId,
                row.scenario,
                row.content,
                row.reporterId,
                FeedbackStatus.valueOf(row.status),
                row.resolution,
                row.requestKey,
                row.createdAt,
                row.updatedBy,
                row.updatedAt,
                row.closedAt,
                row.lockVersion);
    }

    private FeedbackRows.FeedbackRow feedbackRow(Feedback feedback) {
        FeedbackRows.FeedbackRow row = new FeedbackRows.FeedbackRow();
        row.id = feedback.id();
        row.workspaceId = feedback.workspaceId();
        row.assetId = feedback.assetId();
        row.assetVersionId = feedback.assetVersionId();
        row.releaseId = feedback.releaseId();
        row.claimId = feedback.claimId();
        row.scenario = feedback.scenario();
        row.content = feedback.content();
        row.reporterId = feedback.reporterId();
        row.status = feedback.status().name();
        row.resolution = feedback.resolution();
        row.requestKey = feedback.requestKey();
        row.createdAt = feedback.createdAt();
        row.updatedBy = feedback.updatedBy();
        row.updatedAt = feedback.updatedAt();
        row.closedAt = feedback.closedAt();
        row.lockVersion = feedback.lockVersion();
        return row;
    }
}
