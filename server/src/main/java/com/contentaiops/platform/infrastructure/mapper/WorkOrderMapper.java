package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.infrastructure.persistence.entity.*;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.*;

@Mapper
public interface WorkOrderMapper {
    String WORK_ORDER_COLUMNS =
            "id, workspace_id, plan_id, requirement_id, requirement_revision_id, coverage_run_id, gap_id, "
                    + "request_key, path, title, type_code, format_spec, quantity, purpose, audience, channel, "
                    + "region, use_from, use_until, assignee_id, reviewer_id, due_at, requirement_deadline_at, "
                    + "acceptance_items::text AS acceptance_items, staging_asset_id, target_asset_id, status, "
                    + "current_deliverable_id, approved_deliverable_id, published_version_id, rejected_reason, "
                    + "cancel_reason, accepted_at, submitted_at, approved_at, published_at, created_by, created_at, "
                    + "updated_by, updated_at, lock_version";
    String DELIVERABLE_COLUMNS =
            "id, workspace_id, work_order_id, submission_number, request_key, title, file_ids::text AS file_ids, "
                    + "file_digests::text AS file_digests, source_license::text AS source_license, "
                    + "evidence::text AS evidence, notes, status, submitted_by, submitted_at, lock_version";
    String REVIEW_COLUMNS = "id, workspace_id, work_order_id, deliverable_id, reviewer_id, approved, reason, "
            + "checks::text AS checks, created_at";
    String EVENT_COLUMNS = "id, workspace_id, work_order_id, actor_id, event_type, detail, created_at";

    @Select("SELECT id::text FROM work_order WHERE workspace_id = #{workspaceId} AND id = #{workOrderId} FOR UPDATE")
    String lockWorkOrder(@Param("workspaceId") UUID workspaceId, @Param("workOrderId") UUID workOrderId);

    @Select("SELECT "
            + WORK_ORDER_COLUMNS
            + " FROM work_order WHERE workspace_id = #{workspaceId} AND id = #{workOrderId}")
    WorkOrderRow find(@Param("workspaceId") UUID workspaceId, @Param("workOrderId") UUID workOrderId);

    @Select(
            "SELECT "
                    + WORK_ORDER_COLUMNS
                    + " FROM work_order WHERE workspace_id = #{workspaceId} AND created_by = #{actorId} AND request_key = #{requestKey}")
    WorkOrderRow findByRequest(
            @Param("workspaceId") UUID workspaceId,
            @Param("actorId") UUID actorId,
            @Param("requestKey") UUID requestKey);

    @Select(
            """
            <script>
            SELECT
            """
                    + WORK_ORDER_COLUMNS
                    + """
            FROM work_order
            WHERE workspace_id = #{workspaceId}
              <if test="status != null">AND status = CAST(#{status} AS text)</if>
              AND (
                CAST(#{readScope} AS text) = 'ALL'
                <if test="readScope != 'ALL'">
                  OR (CAST(#{readScope} AS text) LIKE '%ASSIGNEE%' AND assignee_id = #{actorId})
                  OR (CAST(#{readScope} AS text) LIKE '%REVIEWER%' AND reviewer_id = #{actorId})
                  OR (CAST(#{readScope} AS text) LIKE '%PUBLISHER%' AND status IN ('APPROVED','PUBLISHED'))
                </if>
              )
            ORDER BY created_at DESC, id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<WorkOrderRow> list(
            @Param("workspaceId") UUID workspaceId,
            @Param("actorId") UUID actorId,
            @Param("readScope") String readScope,
            @Param("status") String status,
            @Param("offset") long offset,
            @Param("limit") int limit);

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

    @Select(
            "SELECT "
                    + DELIVERABLE_COLUMNS
                    + " FROM deliverable_version WHERE workspace_id = #{workspaceId} AND work_order_id = #{workOrderId} AND id = #{deliverableId}")
    DeliverableVersionRow findDeliverable(
            @Param("workspaceId") UUID workspaceId,
            @Param("workOrderId") UUID workOrderId,
            @Param("deliverableId") UUID deliverableId);

    @Select("SELECT "
            + DELIVERABLE_COLUMNS
            + " FROM deliverable_version WHERE workspace_id = #{workspaceId} AND work_order_id = #{workOrderId}"
            + " AND submitted_by = #{submittedBy} AND request_key = #{requestKey}")
    DeliverableVersionRow findDeliverableByRequest(
            @Param("workspaceId") UUID workspaceId,
            @Param("workOrderId") UUID workOrderId,
            @Param("submittedBy") UUID submittedBy,
            @Param("requestKey") UUID requestKey);

    @Select("SELECT "
            + DELIVERABLE_COLUMNS
            + " FROM deliverable_version WHERE workspace_id = #{workspaceId} AND work_order_id = #{workOrderId}"
            + " ORDER BY submission_number DESC")
    List<DeliverableVersionRow> listDeliverables(
            @Param("workspaceId") UUID workspaceId, @Param("workOrderId") UUID workOrderId);

    @Select(
            "SELECT coalesce(max(submission_number), 0) + 1 FROM deliverable_version WHERE workspace_id = #{workspaceId} AND work_order_id = #{workOrderId}")
    int nextSubmissionNumber(@Param("workspaceId") UUID workspaceId, @Param("workOrderId") UUID workOrderId);

    @Insert(
            """
            INSERT INTO deliverable_version (id, workspace_id, work_order_id, submission_number, request_key,
                title, file_ids, file_digests, source_license, evidence, notes, status, submitted_by, submitted_at, lock_version)
            VALUES (#{id}, #{workspaceId}, #{workOrderId}, #{submissionNumber}, #{requestKey}, #{title},
                CAST(#{fileIds} AS jsonb), CAST(#{fileDigests} AS jsonb), CAST(#{sourceLicense} AS jsonb),
                CAST(#{evidence} AS jsonb), #{notes}, #{status}, #{submittedBy}, #{submittedAt}, #{lockVersion})
            """)
    int insertDeliverable(DeliverableVersionRow deliverable);

    @Update(
            """
            UPDATE deliverable_version SET status = #{status}, lock_version = #{lockVersion}
            WHERE workspace_id = #{workspaceId} AND work_order_id = #{workOrderId} AND id = #{id}
              AND lock_version = #{lockVersion} - 1
            """)
    int updateDeliverable(DeliverableVersionRow deliverable);

    @Select("SELECT "
            + REVIEW_COLUMNS
            + " FROM deliverable_review WHERE workspace_id = #{workspaceId} AND deliverable_id = #{deliverableId}")
    DeliverableReviewRow findReview(@Param("workspaceId") UUID workspaceId, @Param("deliverableId") UUID deliverableId);

    @Select("SELECT "
            + REVIEW_COLUMNS
            + " FROM deliverable_review WHERE workspace_id = #{workspaceId} AND work_order_id = #{workOrderId}"
            + " ORDER BY created_at, id")
    List<DeliverableReviewRow> listReviews(
            @Param("workspaceId") UUID workspaceId, @Param("workOrderId") UUID workOrderId);

    @Insert(
            """
            INSERT INTO deliverable_review (id, workspace_id, work_order_id, deliverable_id, reviewer_id,
                approved, reason, checks, created_at)
            VALUES (#{id}, #{workspaceId}, #{workOrderId}, #{deliverableId}, #{reviewerId}, #{approved},
                #{reason}, CAST(#{checks} AS jsonb), #{createdAt})
            """)
    int insertReview(DeliverableReviewRow review);

    @Insert(
            """
            INSERT INTO work_order_event (id, workspace_id, work_order_id, actor_id, event_type, detail, created_at)
            VALUES (#{id}, #{workspaceId}, #{workOrderId}, #{actorId}, #{eventType}, #{detail}, #{createdAt})
            """)
    int insertEvent(WorkOrderEventRow event);

    @Select("SELECT "
            + EVENT_COLUMNS
            + " FROM work_order_event WHERE workspace_id = #{workspaceId} AND work_order_id = #{workOrderId}"
            + " ORDER BY created_at, id")
    List<WorkOrderEventRow> listEvents(@Param("workspaceId") UUID workspaceId, @Param("workOrderId") UUID workOrderId);
}
