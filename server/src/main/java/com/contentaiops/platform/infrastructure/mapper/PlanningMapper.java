package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.infrastructure.persistence.entity.*;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.*;

@Mapper
public interface PlanningMapper {
    String PLAN_COLUMNS = "id, workspace_id, title, purpose, audience, channel, region, timezone, use_from, use_until, "
            + "preparation_deadline, owner_id, status, revision_no, request_key, created_by, created_at, "
            + "updated_by, updated_at, lock_version";
    String REQUIREMENT_COLUMNS =
            "id, workspace_id, plan_id, stable_key, current_revision_no, status, created_by, created_at, "
                    + "updated_by, updated_at, lock_version";
    String REVISION_COLUMNS =
            "id, workspace_id, requirement_id, revision_no, title, type_code, quantity, required, deadline_at, "
                    + "acceptance_items::text AS acceptance_items, change_reason, created_by, created_at";
    String RUN_COLUMNS = "id, workspace_id, plan_id, plan_revision_no, run_number, rules_version, as_of, "
            + "input_watermark::text AS input_watermark, channel_readiness_status, summary::text AS summary, "
            + "plan_snapshot::text AS plan_snapshot, request_key, status, created_by, created_at";
    String LINE_COLUMNS =
            "id, workspace_id, run_id, requirement_id, requirement_revision_id, stable_key, title, type_code, "
                    + "required_item, deadline_at, required_quantity, eligible_quantity, ready_quantity, "
                    + "missing_quantity, pending_listing_quantity, exclusions::text AS exclusions, "
                    + "selected_version_ids::text AS selected_version_ids, "
                    + "selected_asset_ids::text AS selected_asset_ids";
    String GAP_COLUMNS =
            "id, workspace_id, plan_id, requirement_id, requirement_revision_id, latest_run_id, stable_key, "
                    + "audience, status, episode, missing_quantity, reserved_quantity, fulfilled_quantity, "
                    + "last_closed_at, closed_at, created_at, updated_at, lock_version";

    @Select("SELECT id::text FROM planning_plan WHERE workspace_id = #{workspaceId} AND id = #{planId} FOR UPDATE")
    String lockPlan(@Param("workspaceId") UUID workspaceId, @Param("planId") UUID planId);

    @Select("SELECT " + PLAN_COLUMNS + " FROM planning_plan WHERE workspace_id = #{workspaceId} AND id = #{planId}")
    PlanRow findPlan(@Param("workspaceId") UUID workspaceId, @Param("planId") UUID planId);

    @Select(
            "SELECT "
                    + PLAN_COLUMNS
                    + " FROM planning_plan WHERE workspace_id = #{workspaceId} AND created_by = #{actorId} AND request_key = #{requestKey}")
    PlanRow findPlanByRequest(
            @Param("workspaceId") UUID workspaceId,
            @Param("actorId") UUID actorId,
            @Param("requestKey") UUID requestKey);

    @Select(
            "SELECT "
                    + PLAN_COLUMNS
                    + " FROM planning_plan WHERE workspace_id = #{workspaceId} ORDER BY created_at DESC, id DESC LIMIT #{limit} OFFSET #{offset}")
    List<PlanRow> listPlans(
            @Param("workspaceId") UUID workspaceId, @Param("offset") long offset, @Param("limit") int limit);

    @Insert(
            """
            INSERT INTO planning_plan (id, workspace_id, title, purpose, audience, channel, region, timezone,
                use_from, use_until, preparation_deadline, owner_id, status, revision_no, request_key,
                created_by, created_at, updated_by, updated_at, lock_version)
            VALUES (#{id}, #{workspaceId}, #{title}, #{purpose}, #{audience}, #{channel}, #{region}, #{timezone},
                #{useFrom}, #{useUntil}, #{preparationDeadline}, #{ownerId}, #{status}, #{revisionNo}, #{requestKey},
                #{createdBy}, #{createdAt}, #{updatedBy}, #{updatedAt}, #{lockVersion})
            """)
    int insertPlan(PlanRow plan);

    @Update(
            """
            UPDATE planning_plan SET title = #{title}, purpose = #{purpose}, audience = #{audience}, channel = #{channel},
                region = #{region}, timezone = #{timezone}, use_from = #{useFrom}, use_until = #{useUntil},
                preparation_deadline = #{preparationDeadline}, owner_id = #{ownerId}, status = #{status},
                revision_no = #{revisionNo}, updated_by = #{updatedBy}, updated_at = #{updatedAt},
                lock_version = #{lockVersion}
            WHERE workspace_id = #{workspaceId} AND id = #{id} AND lock_version = #{lockVersion} - 1
            """)
    int updatePlan(PlanRow plan);

    @Select(
            "SELECT " + REQUIREMENT_COLUMNS
                    + " FROM planning_requirement WHERE workspace_id = #{workspaceId} AND plan_id = #{planId} AND id = #{requirementId}")
    RequirementRow findRequirement(
            @Param("workspaceId") UUID workspaceId,
            @Param("planId") UUID planId,
            @Param("requirementId") UUID requirementId);

    @Select(
            "SELECT "
                    + REQUIREMENT_COLUMNS
                    + " FROM planning_requirement WHERE workspace_id = #{workspaceId} AND plan_id = #{planId} AND stable_key = #{stableKey}")
    RequirementRow findRequirementByKey(
            @Param("workspaceId") UUID workspaceId, @Param("planId") UUID planId, @Param("stableKey") String stableKey);

    @Select("SELECT "
            + REQUIREMENT_COLUMNS
            + " FROM planning_requirement WHERE workspace_id = #{workspaceId} AND plan_id = #{planId}"
            + " ORDER BY stable_key, id")
    List<RequirementRow> listRequirements(@Param("workspaceId") UUID workspaceId, @Param("planId") UUID planId);

    @Select(
            """
            <script>
            SELECT r.id, r.workspace_id, r.plan_id, r.stable_key, r.current_revision_no, r.status,
                   r.created_by AS requirement_created_by, r.created_at AS requirement_created_at,
                   r.updated_by AS requirement_updated_by, r.updated_at AS requirement_updated_at,
                   r.lock_version, v.id AS revision_id, v.revision_no,
                   v.title AS revision_title, v.type_code AS revision_type_code,
                   v.quantity AS revision_quantity, v.required AS revision_required,
                   v.deadline_at AS revision_deadline_at,
                   v.acceptance_items::text AS revision_acceptance_items,
                   v.change_reason AS revision_change_reason,
                   v.created_by AS revision_created_by, v.created_at AS revision_created_at
            FROM planning_requirement r
            JOIN planning_requirement_revision v
              ON v.workspace_id = r.workspace_id AND v.requirement_id = r.id
             AND v.revision_no = r.current_revision_no
            WHERE r.workspace_id = #{workspaceId} AND r.plan_id = #{planId}
              <if test="activeOnly">AND r.status = 'ACTIVE'</if>
            ORDER BY r.stable_key, r.id
            </script>
            """)
    List<RequirementSnapshotRow> listSnapshotRows(
            @Param("workspaceId") UUID workspaceId,
            @Param("planId") UUID planId,
            @Param("activeOnly") boolean activeOnly);

    @Select(
            "SELECT "
                    + REVISION_COLUMNS
                    + " FROM planning_requirement_revision WHERE workspace_id = #{workspaceId} AND requirement_id = #{requirementId} AND revision_no = #{revisionNo}")
    RequirementRevisionRow findRevision(
            @Param("workspaceId") UUID workspaceId,
            @Param("requirementId") UUID requirementId,
            @Param("revisionNo") int revisionNo);

    @Insert(
            """
            INSERT INTO planning_requirement (id, workspace_id, plan_id, stable_key, current_revision_no, status,
                created_by, created_at, updated_by, updated_at, lock_version)
            VALUES (#{id}, #{workspaceId}, #{planId}, #{stableKey}, #{currentRevisionNo}, #{status},
                #{createdBy}, #{createdAt}, #{updatedBy}, #{updatedAt}, #{lockVersion})
            """)
    int insertRequirement(RequirementRow requirement);

    @Insert(
            """
            INSERT INTO planning_requirement_revision (id, workspace_id, requirement_id, revision_no, title, type_code,
                quantity, required, deadline_at, acceptance_items, change_reason, created_by, created_at)
            VALUES (#{id}, #{workspaceId}, #{requirementId}, #{revisionNo}, #{title}, #{typeCode}, #{quantity},
                #{required}, #{deadlineAt}, CAST(#{acceptanceItems} AS jsonb), #{changeReason}, #{createdBy}, #{createdAt})
            """)
    int insertRevision(RequirementRevisionRow revision);

    @Update(
            """
            UPDATE planning_requirement SET current_revision_no = #{currentRevisionNo}, status = #{status},
                updated_by = #{updatedBy}, updated_at = #{updatedAt}, lock_version = #{lockVersion}
            WHERE workspace_id = #{workspaceId} AND plan_id = #{planId} AND id = #{id}
              AND lock_version = #{lockVersion} - 1
            """)
    int updateRequirement(RequirementRow requirement);

    @Select(
            "SELECT count(*) FROM planning_requirement WHERE workspace_id = #{workspaceId} AND plan_id = #{planId} AND status = 'ACTIVE'")
    int activeRequirementCount(@Param("workspaceId") UUID workspaceId, @Param("planId") UUID planId);

    @Select("SELECT " + RUN_COLUMNS
            + " FROM coverage_run WHERE workspace_id = #{workspaceId} AND plan_id = #{planId} AND id = #{runId}")
    CoverageRunRow findRun(
            @Param("workspaceId") UUID workspaceId, @Param("planId") UUID planId, @Param("runId") UUID runId);

    @Select(
            "SELECT "
                    + RUN_COLUMNS
                    + " FROM coverage_run WHERE workspace_id = #{workspaceId} AND created_by = #{actorId} AND request_key = #{requestKey}")
    CoverageRunRow findRunByRequest(
            @Param("workspaceId") UUID workspaceId,
            @Param("actorId") UUID actorId,
            @Param("requestKey") UUID requestKey);

    @Select("SELECT "
            + RUN_COLUMNS
            + " FROM coverage_run WHERE workspace_id = #{workspaceId} AND plan_id = #{planId} AND status = 'COMPLETED'"
            + " ORDER BY run_number DESC LIMIT 1")
    CoverageRunRow latestRun(@Param("workspaceId") UUID workspaceId, @Param("planId") UUID planId);

    @Select("SELECT "
            + RUN_COLUMNS
            + " FROM coverage_run WHERE workspace_id = #{workspaceId} AND plan_id = #{planId}"
            + " ORDER BY run_number DESC LIMIT #{limit} OFFSET #{offset}")
    List<CoverageRunRow> listRuns(
            @Param("workspaceId") UUID workspaceId,
            @Param("planId") UUID planId,
            @Param("offset") long offset,
            @Param("limit") int limit);

    @Select(
            "SELECT coalesce(max(run_number), 0) + 1 FROM coverage_run WHERE workspace_id = #{workspaceId} AND plan_id = #{planId}")
    int nextRunNumber(@Param("workspaceId") UUID workspaceId, @Param("planId") UUID planId);

    @Insert(
            """
            INSERT INTO coverage_run (id, workspace_id, plan_id, plan_revision_no, run_number, rules_version, as_of,
                input_watermark, channel_readiness_status, summary, plan_snapshot, request_key, status, created_by, created_at)
            VALUES (#{id}, #{workspaceId}, #{planId}, #{planRevisionNo}, #{runNumber}, #{rulesVersion}, #{asOf},
                CAST(#{inputWatermark} AS jsonb), #{channelReadinessStatus}, CAST(#{summary} AS jsonb),
                CAST(#{planSnapshot} AS jsonb), #{requestKey}, #{status}, #{createdBy}, #{createdAt})
            """)
    int insertRun(CoverageRunRow run);

    @Insert(
            """
            INSERT INTO coverage_line (id, workspace_id, run_id, requirement_id, requirement_revision_id,
                stable_key, title, type_code, required_item, deadline_at, required_quantity, eligible_quantity,
                ready_quantity, missing_quantity, pending_listing_quantity, exclusions, selected_version_ids, selected_asset_ids)
            VALUES (#{id}, #{workspaceId}, #{runId}, #{requirementId}, #{requirementRevisionId},
                #{stableKey}, #{title}, #{typeCode}, #{requiredItem}, #{deadlineAt}, #{requiredQuantity},
                #{eligibleQuantity}, #{readyQuantity}, #{missingQuantity}, #{pendingListingQuantity},
                CAST(#{exclusions} AS jsonb), CAST(#{selectedVersionIds} AS jsonb), CAST(#{selectedAssetIds} AS jsonb))
            """)
    int insertLine(CoverageLineRow line);

    @Select("SELECT "
            + LINE_COLUMNS
            + " FROM coverage_line WHERE workspace_id = #{workspaceId} AND run_id = #{runId} ORDER BY stable_key, id")
    List<CoverageLineRow> listLines(@Param("workspaceId") UUID workspaceId, @Param("runId") UUID runId);

    @Select("SELECT " + GAP_COLUMNS + " FROM gap WHERE workspace_id = #{workspaceId} AND id = #{gapId}")
    GapRow findGap(@Param("workspaceId") UUID workspaceId, @Param("gapId") UUID gapId);

    @Select("SELECT id::text FROM gap WHERE workspace_id = #{workspaceId} AND id = #{gapId} FOR UPDATE")
    String lockGap(@Param("workspaceId") UUID workspaceId, @Param("gapId") UUID gapId);

    @Select("SELECT "
            + GAP_COLUMNS
            + " FROM gap WHERE workspace_id = #{workspaceId} AND plan_id = #{planId}"
            + " AND requirement_id = #{requirementId} AND audience = #{audience}")
    GapRow findGapByKey(
            @Param("workspaceId") UUID workspaceId,
            @Param("planId") UUID planId,
            @Param("requirementId") UUID requirementId,
            @Param("audience") String audience);

    @Select("SELECT "
            + GAP_COLUMNS
            + " FROM gap WHERE workspace_id = #{workspaceId} AND plan_id = #{planId}"
            + " ORDER BY CASE status WHEN 'OPEN' THEN 0 ELSE 1 END, missing_quantity DESC, stable_key, id"
            + " LIMIT #{limit} OFFSET #{offset}")
    List<GapRow> listGaps(
            @Param("workspaceId") UUID workspaceId,
            @Param("planId") UUID planId,
            @Param("offset") long offset,
            @Param("limit") int limit);

    @Select("SELECT "
            + GAP_COLUMNS
            + " FROM gap WHERE workspace_id = #{workspaceId} AND plan_id = #{planId} AND status = 'OPEN'"
            + " ORDER BY stable_key, id")
    List<GapRow> listOpenGaps(@Param("workspaceId") UUID workspaceId, @Param("planId") UUID planId);

    @Insert(
            """
            INSERT INTO gap (id, workspace_id, plan_id, requirement_id, requirement_revision_id, latest_run_id,
                stable_key, audience, status, episode, missing_quantity, reserved_quantity, fulfilled_quantity,
                last_closed_at, closed_at, created_at, updated_at, lock_version)
            VALUES (#{id}, #{workspaceId}, #{planId}, #{requirementId}, #{requirementRevisionId}, #{latestRunId},
                #{stableKey}, #{audience}, #{status}, #{episode}, #{missingQuantity}, #{reservedQuantity},
                #{fulfilledQuantity}, #{lastClosedAt}, #{closedAt}, #{createdAt}, #{updatedAt}, #{lockVersion})
            """)
    int insertGap(GapRow gap);

    @Update(
            """
            UPDATE gap SET requirement_revision_id = #{requirementRevisionId}, latest_run_id = #{latestRunId},
                status = #{status}, episode = #{episode}, missing_quantity = #{missingQuantity},
                reserved_quantity = #{reservedQuantity}, fulfilled_quantity = #{fulfilledQuantity},
                last_closed_at = #{lastClosedAt}, closed_at = #{closedAt}, updated_at = #{updatedAt},
                lock_version = #{lockVersion}
            WHERE workspace_id = #{workspaceId} AND id = #{id} AND lock_version = #{lockVersion} - 1
            """)
    int updateGap(GapRow gap);
}
