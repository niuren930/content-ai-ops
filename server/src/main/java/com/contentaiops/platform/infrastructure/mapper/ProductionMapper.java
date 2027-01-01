package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.application.port.out.workorder.ProductionFacts;
import java.util.List;
import org.apache.ibatis.annotations.*;

/** 先按看板权限收窄任务，再取最终通过稿与首审，避免多次送审重复计入整单。 */
@Mapper
public interface ProductionMapper extends ProductionFacts {
    /** 首审由不可变提交序号确定，后续审核不会覆盖首轮结果。截止队列排除取消，首审队列保留已实际发生的审核。 */
    String FACTS =
            """
        <bind name="actorId" value="scope.actorId"/><bind name="readScope" value="scope.readScope"/>
        WITH visible AS (
          SELECT workspace_id,id,title,type_code,status,assignee_id,due_at,approved_deliverable_id FROM work_order
          WHERE workspace_id=#{scope.workspaceId} AND created_at &lt;= #{scope.window.observedAt}
          <if test="scope.unitId != null">AND EXISTS (SELECT 1 FROM membership_unit u WHERE u.workspace_id=work_order.workspace_id AND u.user_id=work_order.assignee_id AND u.unit_id=#{scope.unitId})</if>
          <if test="scope.typeCode != null">AND type_code=#{scope.typeCode}</if>
        """
                    + WorkOrderMapper.READ_SCOPE
                    + """
        ), facts AS (
          SELECT o.*,accepted.submitted_at AS approved_submission_at,history.first_reviewed_at,history.first_passed,
                 coalesce(history.rejections,0) AS rejections,
                 (o.status != 'CANCELLED' <if test="scope.window.from != null">
                     AND o.due_at >= #{scope.window.from} AND o.due_at &lt; #{scope.window.until}</if>) AS due,
                 (history.first_reviewed_at IS NOT NULL <if test="scope.window.from != null">
                     AND history.first_reviewed_at >= #{scope.window.from} AND history.first_reviewed_at &lt; #{scope.window.until}</if>) AS reviewed
          FROM visible o LEFT JOIN deliverable_version accepted ON accepted.workspace_id=o.workspace_id
            AND accepted.work_order_id=o.id AND accepted.id=o.approved_deliverable_id AND accepted.status='APPROVED'
          LEFT JOIN LATERAL (
            SELECT r.created_at AS first_reviewed_at,r.approved AS first_passed,
                   count(*) FILTER (WHERE NOT r.approved) OVER () AS rejections
            FROM deliverable_version d JOIN deliverable_review r ON r.workspace_id=d.workspace_id AND r.deliverable_id=d.id AND r.work_order_id=d.work_order_id
            WHERE d.workspace_id=o.workspace_id AND d.work_order_id=o.id AND r.created_at &lt;= #{scope.window.observedAt}
            ORDER BY d.submission_number LIMIT 1
          ) history ON true
        ), classified AS (
          SELECT *,due AND approved_submission_at &lt; due_at AS timely,
                 due AND approved_submission_at >= due_at AS late,
                 due AND approved_submission_at IS NULL AND due_at &lt;= #{scope.window.observedAt} AS overdue
          FROM facts WHERE due OR reviewed
        )
        """;
    /** 计数与次数使用不同列，排名先按总退回次数，再按稳定类型编码。 */
    @Override
    @Select(
            "<script>" + FACTS
                    + """
        SELECT type_code,count(*) FILTER (WHERE due) AS due,count(*) FILTER (WHERE timely) AS on_time,
          count(*) FILTER (WHERE late) AS late,count(*) FILTER (WHERE overdue) AS overdue,
          count(*) FILTER (WHERE reviewed) AS reviewed,count(*) FILTER (WHERE reviewed AND first_passed) AS first_passed,
          coalesce(sum(rejections) FILTER (WHERE reviewed),0)::bigint AS returns,
          count(*) FILTER (WHERE reviewed AND status IN ('UNASSIGNED','ASSIGNED','IN_PROGRESS','CHANGES_REQUESTED','IN_REVIEW')) AS in_progress
        FROM classified GROUP BY type_code ORDER BY returns DESC,type_code
        </script>
        """)
    List<Totals> totals(@Param("scope") Scope scope);
    /** 明细只取用户选择的队列及页码，不能用当前页推算总体。 */
    @Override
    @Select(
            "<script>" + FACTS
                    + """
        SELECT id,title,type_code,status,assignee_id,due_at,approved_submission_at,first_reviewed_at,first_passed,rejections AS returns
        FROM classified WHERE
        <choose>
          <when test="focus.name()=='REWORK'"> reviewed AND rejections>0 ORDER BY rejections DESC,first_reviewed_at DESC,id</when>
          <when test="focus.name()=='FIRST_REVIEW'"> reviewed ORDER BY first_reviewed_at DESC,id</when>
          <when test="focus.name()=='OVERDUE'"> overdue ORDER BY due_at,id</when>
          <when test="focus.name()=='LATE'"> late ORDER BY due_at,id</when>
          <otherwise> due ORDER BY overdue DESC,due_at,id</otherwise>
        </choose>
        LIMIT #{limit} OFFSET #{offset}
        </script>
        """)
    List<Evidence> evidence(
            @Param("scope") Scope scope,
            @Param("focus") Focus focus,
            @Param("offset") long offset,
            @Param("limit") int limit);
}
