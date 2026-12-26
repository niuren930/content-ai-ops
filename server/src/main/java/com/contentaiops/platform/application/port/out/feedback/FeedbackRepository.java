package com.contentaiops.platform.application.port.out.feedback;

import com.contentaiops.platform.domain.feedback.Feedback;
import com.contentaiops.platform.domain.feedback.FeedbackAction;
import com.contentaiops.platform.domain.feedback.FeedbackEvent;
import com.contentaiops.platform.domain.feedback.FeedbackStatus;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 反馈、后续行动和时间线的持久化端口。 */
public interface FeedbackRepository {
    Optional<Feedback> find(UUID workspaceId, UUID feedbackId);

    Optional<Feedback> findByRequest(UUID workspaceId, UUID reporterId, UUID requestKey);

    List<Feedback> list(UUID workspaceId, UUID reporterId, FeedbackStatus status, long offset, int limit);

    void create(Feedback feedback);

    Feedback update(Feedback feedback);

    void createAction(FeedbackAction action);

    List<FeedbackAction> listActions(UUID workspaceId, UUID feedbackId);

    void appendEvent(FeedbackEvent event);

    List<FeedbackEvent> listEvents(UUID workspaceId, UUID feedbackId);
}
