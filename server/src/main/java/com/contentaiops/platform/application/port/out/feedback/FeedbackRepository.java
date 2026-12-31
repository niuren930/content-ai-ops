package com.contentaiops.platform.application.port.out.feedback;

import com.contentaiops.platform.domain.feedback.Feedback;
import com.contentaiops.platform.domain.feedback.FeedbackAction;
import com.contentaiops.platform.domain.feedback.FeedbackEvent;
import com.contentaiops.platform.domain.feedback.FeedbackStatus;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 反馈、后续行动和时间线的持久化端口。 */
public interface FeedbackRepository {
    /** 按工作空间与反馈 ID 查询反馈，防止跨租户访问。 */
    Optional<Feedback> find(UUID workspaceId, UUID feedbackId);

    /** 按提交人幂等键查询已登记反馈，用于创建请求幂等判断。 */
    Optional<Feedback> findByRequest(UUID workspaceId, UUID reporterId, UUID requestKey);

    /**
     * 由应用层确定可见范围和自然日边界，明细与统计共用。
     * @param workspaceId 已授权的空间
     * @param reporterId 限定本人，广域读者为空
     * @param status 精确状态
     * @param pending 仅待跟进
     * @param linked 是否关联领取，空表示不限
     * @param scenario 场景原文
     * @param keyword 正文、场景或关联标识中的字面片段
     * @param since 登记起点，含
     * @param until 登记终点，不含
     */
    record Filter(
            UUID workspaceId,
            UUID reporterId,
            FeedbackStatus status,
            boolean pending,
            Boolean linked,
            String scenario,
            String keyword,
            OffsetDateTime since,
            OffsetDateTime until) {}

    /**
     * 统计分组，不携带反馈正文和人员标识。
     * @param dimension 统计维度
     * @param label 日期、状态或场景名
     * @param amount 组内反馈条数
     */
    record Group(String dimension, String label, long amount) {}

    /** 只查询指定页和用于判断下一页的附加行。 */
    List<Feedback> list(Filter filter, long offset, int limit);

    /** 在同一个数据库快照内汇总自然日、状态和前五个场景。 */
    List<Group> aggregate(Filter filter, String zone);

    /** 新增反馈记录。 */
    void create(Feedback feedback);

    /** 按乐观锁版本号更新反馈状态与处置信息。 */
    Feedback update(Feedback feedback);

    /** 新增反馈处置行动记录，关联修订资产或下一轮需求。 */
    void createAction(FeedbackAction action);

    /** 按工作空间与反馈 ID 查询全部处置行动。 */
    List<FeedbackAction> listActions(UUID workspaceId, UUID feedbackId);

    /** 追加反馈处理时间线事件。 */
    void appendEvent(FeedbackEvent event);

    /** 按工作空间与反馈 ID 查询时间线事件列表。 */
    List<FeedbackEvent> listEvents(UUID workspaceId, UUID feedbackId);
}
