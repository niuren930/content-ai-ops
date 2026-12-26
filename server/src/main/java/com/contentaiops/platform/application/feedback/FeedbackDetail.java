package com.contentaiops.platform.application.feedback;

import com.contentaiops.platform.domain.feedback.Feedback;
import com.contentaiops.platform.domain.feedback.FeedbackAction;
import com.contentaiops.platform.domain.feedback.FeedbackEvent;
import java.util.List;

/** 反馈详情、转出行动和完整处理时间线。 */
public record FeedbackDetail(Feedback feedback, List<FeedbackAction> actions, List<FeedbackEvent> events) {}
