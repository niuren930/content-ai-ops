package com.contentaiops.platform.application.port.out.workorder;

import com.contentaiops.platform.domain.insights.MetricPeriod;
import com.contentaiops.platform.domain.workorder.WorkOrderStatus;
import java.time.OffsetDateTime;
import java.util.*;

/** 制作统计只读端口，查询范围只从应用授权和固定枚举生成。 */
public interface ProductionFacts {
    /** 制作与审核共同的观察范围。
     * @param workspaceId 当前空间
     * @param actorId 当前账号
     * @param readScope 与任务看板一致的读取范围
     * @param window 服务器计算的自然日窗口和观察时刻
     * @param unitId 按观察时受派人的组织归属筛选，需成员管理权限
     * @param typeCode 可选的精确资料类型
     */
    record Scope(
            UUID workspaceId,
            UUID actorId,
            String readScope,
            MetricPeriod.Window window,
            UUID unitId,
            String typeCode) {}
    /** 明细筛选，不改变已选类型及时间范围内的汇总。 */
    enum Focus {
        /** 窗口内应交的非取消单。 */
        DELIVERY,
        /** 已过截止仍无合格稿。 */
        OVERDUE,
        /** 最终通过稿在截止时或以后提交。 */
        LATE,
        /** 窗口内首次审核。 */
        FIRST_REVIEW,
        /** 窗口内首审且发生退回。 */
        REWORK
    }
    /** 每个资料类型的整单计数。
     * @param typeCode 派单时资料类型
     * @param due 应交单数
     * @param onTime 最终通过稿在截止前提交的单数
     * @param late 最终通过稿在截止时或以后提交的单数
     * @param overdue 到期仍无通过稿的单数
     * @param reviewed 首审单数
     * @param firstPassed 首次审核即通过的单数
     * @param returns 首审队列截至观察时刻的退回总次数
     * @param inProgress 首审后仍在制作或复审的单数
     */
    record Totals(
            String typeCode,
            long due,
            long onTime,
            long late,
            long overdue,
            long reviewed,
            long firstPassed,
            long returns,
            long inProgress) {}
    /** 有权限的单据定位和时间证据，不读取稿件原文。
     * @param id 制作单标识
     * @param title 制作单标题
     * @param typeCode 派单资料类型
     * @param status 当前任务状态
     * @param assigneeId 当前受派人，未分派时为空
     * @param dueAt 制作截止时刻
     * @param approvedSubmissionAt 最终通过稿的提交时间
     * @param firstReviewedAt 首次有效审核时间
     * @param firstPassed 是否首审通过，无审核时缺省
     * @param returns 本单截至观察时刻的退回次数
     */
    record Evidence(
            UUID id,
            String title,
            String typeCode,
            WorkOrderStatus status,
            UUID assigneeId,
            OffsetDateTime dueAt,
            OffsetDateTime approvedSubmissionAt,
            OffsetDateTime firstReviewedAt,
            Boolean firstPassed,
            long returns) {}
    /** 按资料类型聚合授权范围中的全部单据，不依赖明细页。 */
    List<Totals> totals(Scope scope);
    /** 先按同一范围和口径筛选再稳定分页。 */
    List<Evidence> evidence(Scope scope, Focus focus, long offset, int limit);
}
