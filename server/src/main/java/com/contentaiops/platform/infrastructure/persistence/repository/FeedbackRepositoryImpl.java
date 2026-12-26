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

    /** 创建反馈仓储并注入 Mapper。 */
    public FeedbackRepositoryImpl(FeedbackMapper mapper) {
        this.mapper = mapper;
    }

    /** 按工作空间与反馈 ID 查询反馈。 */
    @Override
    public Optional<Feedback> find(UUID workspaceId, UUID feedbackId) {
        return Optional.ofNullable(mapper.find(workspaceId, feedbackId)).map(this::feedback);
    }

    /** 按工作空间、反馈人与幂等请求键查询反馈，用于请求重放。 */
    @Override
    public Optional<Feedback> findByRequest(UUID workspaceId, UUID reporterId, UUID requestKey) {
        return Optional.ofNullable(mapper.findByRequest(workspaceId, reporterId, requestKey))
                .map(this::feedback);
    }

    /** 按可选反馈人与状态分页查询反馈，并还原为领域对象。 */
    @Override
    public List<Feedback> list(UUID workspaceId, UUID reporterId, FeedbackStatus status, long offset, int limit) {
        // 空状态不参与过滤，枚举值转换为数据库字符串
        return mapper.list(workspaceId, reporterId, status == null ? null : status.name(), offset, limit).stream()
                .map(this::feedback)
                .toList();
    }

    /** 写入新反馈。 */
    @Override
    public void create(Feedback feedback) {
        mapper.insert(feedbackRow(feedback));
    }

    /** 以乐观锁更新反馈，影响行数不为 1 时抛出并发冲突异常。 */
    @Override
    public Feedback update(Feedback feedback) {
        // 乐观锁不匹配或记录不存在时抛出并发冲突
        if (mapper.update(feedbackRow(feedback)) != 1) {
            throw new ApplicationExceptions.Conflict("反馈已被其他请求修改，请刷新后重试");
        }
        return feedback;
    }

    /** 追加反馈的后续行动。 */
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

    /** 查询反馈的后续行动列表并还原为领域对象。 */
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

    /** 追加反馈时间线事件。 */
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

    /** 查询反馈时间线事件并还原为领域对象。 */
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

    /** 将反馈持久化行还原为领域反馈对象。 */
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

    /** 将领域反馈转换为持久化行。 */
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
