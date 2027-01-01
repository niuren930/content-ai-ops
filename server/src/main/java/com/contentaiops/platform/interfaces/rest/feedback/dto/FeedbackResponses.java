package com.contentaiops.platform.interfaces.rest.feedback.dto;

import com.contentaiops.platform.application.feedback.FeedbackApplicationService;
import com.contentaiops.platform.application.feedback.FeedbackDetail;
import com.contentaiops.platform.domain.feedback.Feedback;
import com.contentaiops.platform.domain.feedback.FeedbackAction;
import com.contentaiops.platform.domain.feedback.FeedbackEvent;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 反馈、行动与时间线响应。 */
public final class FeedbackResponses {
    /** 工具类不允许实例化。 */
    private FeedbackResponses() {}

    /**
     * 高频场景按数组传递，纯数字名称也能保留排名。
     * @param scenario 场景原文
     * @param count 登记条数
     */
    public record Scenario(String scenario, long count) {}

    /**
     * 统计响应只传递汇总值。
     * @param start 首日
     * @param end 末日
     * @param timezone 工作空间时区
     * @param observedAt 统计时刻
     * @param counts 各状态条数
     * @param days 各登记日条数，省略零值
     * @param scenarios 高频场景排名
     * @param closedRate 按登记窗口及当前状态计算的关闭率
     * @param personal 是否只统计本人反馈
     */
    public record Report(
            LocalDate start,
            LocalDate end,
            String timezone,
            OffsetDateTime observedAt,
            Map<String, Long> counts,
            Map<String, Long> days,
            List<Scenario> scenarios,
            com.contentaiops.platform.domain.insights.Metric closedRate,
            boolean personal) {
        /** 在接口边界固定排名顺序。 */
        public static Report from(FeedbackApplicationService.Report report) {
            return new Report(
                    report.start(),
                    report.end(),
                    report.timezone(),
                    report.observedAt(),
                    report.counts(),
                    report.days(),
                    report.scenarios().entrySet().stream()
                            .map(entry -> new Scenario(entry.getKey(), entry.getValue()))
                            .toList(),
                    report.closedRate(),
                    report.personal());
        }
    }

    /** 反馈主体响应视图，包含绑定信息、状态、解决结果与并发版本号。 */
    public record FeedbackView(
            UUID id,
            UUID workspaceId,
            UUID assetId,
            UUID assetVersionId,
            UUID releaseId,
            UUID claimId,
            String scenario,
            String content,
            UUID reporterId,
            String status,
            String resolution,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt,
            OffsetDateTime closedAt,
            long lockVersion) {
        /** 将领域反馈转换为响应视图。 */
        public static FeedbackView from(Feedback feedback) {
            return new FeedbackView(
                    feedback.id(),
                    feedback.workspaceId(),
                    feedback.assetId(),
                    feedback.assetVersionId(),
                    feedback.releaseId(),
                    feedback.claimId(),
                    feedback.scenario(),
                    feedback.content(),
                    feedback.reporterId(),
                    feedback.status().name(),
                    feedback.resolution(),
                    feedback.createdAt(),
                    feedback.updatedAt(),
                    feedback.closedAt(),
                    feedback.lockVersion());
        }
    }

    /** 反馈处置行动响应视图，包含目标资产与转入的计划/需求标识。 */
    public record ActionView(
            UUID id,
            String actionType,
            String summary,
            UUID targetAssetId,
            UUID planId,
            UUID requirementId,
            UUID createdBy,
            OffsetDateTime createdAt) {
        /** 将领域处置行动转换为响应视图。 */
        public static ActionView from(FeedbackAction action) {
            return new ActionView(
                    action.id(),
                    action.actionType().name(),
                    action.summary(),
                    action.targetAssetId(),
                    action.planId(),
                    action.requirementId(),
                    action.createdBy(),
                    action.createdAt());
        }
    }

    /** 反馈时间线事件响应视图。 */
    public record EventView(UUID id, String eventType, UUID actorId, String detail, OffsetDateTime createdAt) {
        /** 将领域反馈事件转换为响应视图。 */
        public static EventView from(FeedbackEvent event) {
            return new EventView(
                    event.id(), event.eventType().name(), event.actorId(), event.detail(), event.createdAt());
        }
    }

    /** 反馈详情响应视图，组合反馈主体、处置行动与时间线。 */
    public record Detail(FeedbackView feedback, List<ActionView> actions, List<EventView> events) {
        /** 将应用层反馈详情转换为响应视图。 */
        public static Detail from(FeedbackDetail detail) {
            return new Detail(
                    FeedbackView.from(detail.feedback()),
                    detail.actions().stream().map(ActionView::from).toList(),
                    detail.events().stream().map(EventView::from).toList());
        }
    }
}
