package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.infrastructure.persistence.entity.*;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.*;

@Mapper
public interface WorkOrderMapper {
    String WORK_ORDER_COLUMNS =
            "id, workspace_id, plan_id, requirement_id, requirement_revision_id, coverage_run_id, gap_id, "
                    + "(SELECT m.match_fields::text FROM requirement_matching m WHERE m.workspace_id=work_order.workspace_id AND m.revision_id=work_order.requirement_revision_id) AS business_fields, "
                    + "(SELECT ct.definition::text FROM requirement_type_revision rt JOIN content_type_revision ct ON ct.workspace_id=rt.workspace_id AND ct.type_code=rt.type_code AND ct.revision=rt.type_revision WHERE rt.workspace_id=work_order.workspace_id AND rt.requirement_revision_id=work_order.requirement_revision_id) AS type_rule, "
                    + "request_key, path, title, type_code, format_spec, quantity, purpose, audience, channel, "
                    + "region, use_from, use_until, assignee_id, reviewer_id, due_at, requirement_deadline_at, "
                    + "acceptance_items::text AS acceptance_items, staging_asset_id, target_asset_id, status, "
                    + "current_deliverable_id, approved_deliverable_id, published_version_id, rejected_reason, "
                    + "cancel_reason, accepted_at, submitted_at, approved_at, published_at, created_by, created_at, "
                    + "updated_by, updated_at, lock_version";
    String DELIVERABLE_COLUMNS =
            "id, workspace_id, work_order_id, submission_number, request_key, title, file_ids::text AS file_ids, "
                    + "file_digests::text AS file_digests, source_license::text AS source_license, "
                    + "evidence::text AS evidence, notes, status, submitted_by, submitted_at, lock_version, "
                    + "(SELECT d.fields::text FROM industry_delivery d WHERE d.workspace_id=deliverable_version.workspace_id AND d.deliverable_id=deliverable_version.id) AS business_fields";
    String REVIEW_COLUMNS = "id, workspace_id, work_order_id, deliverable_id, reviewer_id, approved, reason, "
            + "checks::text AS checks, created_at";
    String EVENT_COLUMNS = "id, workspace_id, work_order_id, actor_id, event_type, detail, created_at";

    /** 按工作空间与制作单 ID 获取行级更新锁（FOR UPDATE），返回文本 ID，不存在时返回 null。 */
    @Select("SELECT id::text FROM work_order WHERE workspace_id = #{workspaceId} AND id = #{workOrderId} FOR UPDATE")
    String lockWorkOrder(@Param("workspaceId") UUID workspaceId, @Param("workOrderId") UUID workOrderId);

    /** 按工作空间与制作单 ID 查询制作单行，JSON 列以文本返回。 */
    @Select("SELECT "
            + WORK_ORDER_COLUMNS
            + " FROM work_order WHERE workspace_id = #{workspaceId} AND id = #{workOrderId}")
    WorkOrderRow find(@Param("workspaceId") UUID workspaceId, @Param("workOrderId") UUID workOrderId);

    /** 按工作空间、创建人与幂等请求键查询制作单。 */
    @Select(
            "SELECT "
                    + WORK_ORDER_COLUMNS
                    + " FROM work_order WHERE workspace_id = #{workspaceId} AND created_by = #{actorId} AND request_key = #{requestKey}")
    WorkOrderRow findByRequest(
            @Param("workspaceId") UUID workspaceId,
            @Param("actorId") UUID actorId,
            @Param("requestKey") UUID requestKey);

    /** 看板和明细导出使用完全相同的受派、审核和发布范围。 */
    String READ_SCOPE =
            """
              AND (
                CAST(#{readScope} AS text) = 'ALL'
                  OR (CAST(#{readScope} AS text) LIKE '%ASSIGNEE%' AND assignee_id = #{actorId})
                  OR (CAST(#{readScope} AS text) LIKE '%REVIEWER%' AND reviewer_id = #{actorId})
                  OR (CAST(#{readScope} AS text) LIKE '%PUBLISHER%' AND status IN ('APPROVED','PUBLISHED'))
              )
            """;

    /** 按工作空间与状态分页查询制作单；readScope 非 ALL 时按指派、审核或发布范围收敛可见记录。 */
    @Select(
            """
            <script>
            SELECT
            """
                    + WORK_ORDER_COLUMNS
                    // 文本块会去掉首行换行，显式分隔列名与 FROM，防止看板分页生成非法 SQL。
                    + " "
                    + """
            FROM work_order
            WHERE workspace_id = #{workspaceId}
              <if test="status != null">AND status = CAST(#{status} AS text)</if>
            """
                    + READ_SCOPE
                    + """
            <choose>
              <when test="priority != null">
                AND status NOT IN ('CANCELLED','PUBLISHED')
                ORDER BY CASE WHEN
                  (#{priority.manage} AND status='UNASSIGNED')
                  OR (#{priority.review} AND status='IN_REVIEW' AND reviewer_id=#{actorId})
                  OR (#{priority.publish} AND status='APPROVED')
                  OR (#{priority.execute} AND status IN ('ASSIGNED','IN_PROGRESS','CHANGES_REQUESTED') AND assignee_id=#{actorId})
                THEN 0 ELSE 1 END, due_at, created_at DESC, id DESC
              </when>
              <otherwise>ORDER BY created_at DESC, id DESC</otherwise>
            </choose>
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<WorkOrderRow> list(
            @Param("workspaceId") UUID workspaceId,
            @Param("actorId") UUID actorId,
            @Param("readScope") String readScope,
            @Param("status") String status,
            @Param("priority")
                    com.contentaiops.platform.application.port.out.workorder.WorkOrderRepository.Priority priority,
            @Param("offset") long offset,
            @Param("limit") int limit);

    /** 插入制作单，验收项 JSON 以文本 CAST 写入。 */
    @Insert(
            """
            INSERT INTO work_order (id, workspace_id, plan_id, requirement_id, requirement_revision_id,
                coverage_run_id, gap_id, request_key, path, title, type_code, format_spec, quantity,
                purpose, audience, channel, region, use_from, use_until, assignee_id, reviewer_id, due_at,
                requirement_deadline_at, acceptance_items, staging_asset_id, target_asset_id, status, current_deliverable_id,
                approved_deliverable_id, published_version_id, rejected_reason, cancel_reason, accepted_at,
                submitted_at, approved_at, published_at, created_by, created_at, updated_by, updated_at, lock_version)
            VALUES (#{id}, #{workspaceId}, #{planId}, #{requirementId}, #{requirementRevisionId}, #{coverageRunId},
                #{gapId}, #{requestKey}, #{path}, #{title}, #{typeCode}, #{formatSpec}, #{quantity}, #{purpose},
                #{audience}, #{channel}, #{region}, #{useFrom}, #{useUntil}, #{assigneeId}, #{reviewerId}, #{dueAt},
                #{requirementDeadlineAt}, CAST(#{acceptanceItems} AS jsonb), #{stagingAssetId}, #{targetAssetId}, #{status},
                #{currentDeliverableId}, #{approvedDeliverableId}, #{publishedVersionId}, #{rejectedReason},
                #{cancelReason}, #{acceptedAt}, #{submittedAt}, #{approvedAt}, #{publishedAt}, #{createdBy},
                #{createdAt}, #{updatedBy}, #{updatedAt}, #{lockVersion})
            """)
    int insertWorkOrder(WorkOrderRow workOrder);

    /** 以乐观锁更新制作单流转字段与状态；WHERE 使用 lockVersion - 1 匹配旧版本。 */
    @Update(
            """
            UPDATE work_order SET assignee_id = #{assigneeId}, reviewer_id = #{reviewerId}, due_at = #{dueAt},
                status = #{status}, current_deliverable_id = #{currentDeliverableId},
                approved_deliverable_id = #{approvedDeliverableId}, published_version_id = #{publishedVersionId},
                rejected_reason = #{rejectedReason}, cancel_reason = #{cancelReason}, accepted_at = #{acceptedAt},
                submitted_at = #{submittedAt}, approved_at = #{approvedAt}, published_at = #{publishedAt},
                updated_by = #{updatedBy}, updated_at = #{updatedAt}, lock_version = #{lockVersion}
            WHERE workspace_id = #{workspaceId} AND id = #{id} AND lock_version = #{lockVersion} - 1
            """)
    int updateWorkOrder(WorkOrderRow workOrder);

    /** 按工作空间、制作单与稿件 ID 查询稿件版本。 */
    @Select(
            "SELECT "
                    + DELIVERABLE_COLUMNS
                    + " FROM deliverable_version WHERE workspace_id = #{workspaceId} AND work_order_id = #{workOrderId} AND id = #{deliverableId}")
    DeliverableVersionRow findDeliverable(
            @Param("workspaceId") UUID workspaceId,
            @Param("workOrderId") UUID workOrderId,
            @Param("deliverableId") UUID deliverableId);

    /** 按工作空间、制作单、提交人与幂等请求键查询稿件版本。 */
    @Select("SELECT "
            + DELIVERABLE_COLUMNS
            + " FROM deliverable_version WHERE workspace_id = #{workspaceId} AND work_order_id = #{workOrderId}"
            + " AND submitted_by = #{submittedBy} AND request_key = #{requestKey}")
    DeliverableVersionRow findDeliverableByRequest(
            @Param("workspaceId") UUID workspaceId,
            @Param("workOrderId") UUID workOrderId,
            @Param("submittedBy") UUID submittedBy,
            @Param("requestKey") UUID requestKey);

    /** 按提交序号倒序查询制作单的全部稿件版本。 */
    @Select("SELECT "
            + DELIVERABLE_COLUMNS
            + " FROM deliverable_version WHERE workspace_id = #{workspaceId} AND work_order_id = #{workOrderId}"
            + " ORDER BY submission_number DESC")
    List<DeliverableVersionRow> listDeliverables(
            @Param("workspaceId") UUID workspaceId, @Param("workOrderId") UUID workOrderId);

    /** 计算制作单下一个稿件提交序号，即当前最大序号加一。 */
    @Select(
            "SELECT coalesce(max(submission_number), 0) + 1 FROM deliverable_version WHERE workspace_id = #{workspaceId} AND work_order_id = #{workOrderId}")
    int nextSubmissionNumber(@Param("workspaceId") UUID workspaceId, @Param("workOrderId") UUID workOrderId);

    /** 插入稿件版本，文件 ID、摘要、来源许可与证据等 JSON 字段以文本 CAST 写入。 */
    @Insert(
            """
            INSERT INTO deliverable_version (id, workspace_id, work_order_id, submission_number, request_key,
                title, file_ids, file_digests, source_license, evidence, notes, status, submitted_by, submitted_at, lock_version)
            VALUES (#{id}, #{workspaceId}, #{workOrderId}, #{submissionNumber}, #{requestKey}, #{title},
                CAST(#{fileIds} AS jsonb), CAST(#{fileDigests} AS jsonb), CAST(#{sourceLicense} AS jsonb),
                CAST(#{evidence} AS jsonb), #{notes}, #{status}, #{submittedBy}, #{submittedAt}, #{lockVersion})
            """)
    int insertDeliverable(DeliverableVersionRow deliverable);

    /** 以乐观锁更新稿件状态；WHERE 使用 lockVersion - 1 匹配旧版本。 */
    @Update(
            """
            UPDATE deliverable_version SET status = #{status}, lock_version = #{lockVersion}
            WHERE workspace_id = #{workspaceId} AND work_order_id = #{workOrderId} AND id = #{id}
              AND lock_version = #{lockVersion} - 1
            """)
    int updateDeliverable(DeliverableVersionRow deliverable);

    /** 按工作空间与稿件 ID 查询审核记录。 */
    @Select("SELECT "
            + REVIEW_COLUMNS
            + " FROM deliverable_review WHERE workspace_id = #{workspaceId} AND deliverable_id = #{deliverableId}")
    DeliverableReviewRow findReview(@Param("workspaceId") UUID workspaceId, @Param("deliverableId") UUID deliverableId);

    /** 按创建时间与 ID 升序查询制作单的全部稿件审核记录。 */
    @Select("SELECT "
            + REVIEW_COLUMNS
            + " FROM deliverable_review WHERE workspace_id = #{workspaceId} AND work_order_id = #{workOrderId}"
            + " ORDER BY created_at, id")
    List<DeliverableReviewRow> listReviews(
            @Param("workspaceId") UUID workspaceId, @Param("workOrderId") UUID workOrderId);

    /** 插入稿件审核记录，检查项 JSON 以文本 CAST 写入。 */
    @Insert(
            """
            INSERT INTO deliverable_review (id, workspace_id, work_order_id, deliverable_id, reviewer_id,
                approved, reason, checks, created_at)
            VALUES (#{id}, #{workspaceId}, #{workOrderId}, #{deliverableId}, #{reviewerId}, #{approved},
                #{reason}, CAST(#{checks} AS jsonb), #{createdAt})
            """)
    int insertReview(DeliverableReviewRow review);

    /** 追加制作单时间线事件。 */
    @Insert(
            """
            INSERT INTO work_order_event (id, workspace_id, work_order_id, actor_id, event_type, detail, created_at)
            VALUES (#{id}, #{workspaceId}, #{workOrderId}, #{actorId}, #{eventType}, #{detail}, #{createdAt})
            """)
    int insertEvent(WorkOrderEventRow event);

    /** 按创建时间与 ID 升序查询制作单时间线事件。 */
    @Select("SELECT "
            + EVENT_COLUMNS
            + " FROM work_order_event WHERE workspace_id = #{workspaceId} AND work_order_id = #{workOrderId}"
            + " ORDER BY created_at, id")
    List<WorkOrderEventRow> listEvents(@Param("workspaceId") UUID workspaceId, @Param("workOrderId") UUID workOrderId);
}
