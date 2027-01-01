package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.infrastructure.persistence.entity.*;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.*;

@Mapper
public interface PlanningMapper {
    /** 查询到期未冻结的计划，最多一百个供后台分批执行。 */
    @Select(
            "SELECT p.* FROM planning_plan p WHERE EXISTS(SELECT 1 FROM coverage_deadline_snapshot d WHERE d.workspace_id=p.workspace_id AND d.plan_id=p.id AND d.status='PENDING' AND d.deadline_at <= clock_timestamp()) ORDER BY p.id LIMIT 100")
    List<com.contentaiops.platform.infrastructure.persistence.entity.PlanRow> dueDeadlineRows();

    String PLAN_COLUMNS = "id, workspace_id, title, purpose, audience, channel, region, timezone, use_from, use_until, "
            + "preparation_deadline, owner_id, status, revision_no, request_key, created_by, created_at, "
            + "updated_by, updated_at, lock_version";
    String REQUIREMENT_COLUMNS =
            "id, workspace_id, plan_id, stable_key, current_revision_no, status, created_by, created_at, "
                    + "updated_by, updated_at, lock_version";
    /** 按空间和不可变需求修订读取配置，单项查看与批量加载共用。 */
    String TYPE_JOIN =
            " LEFT JOIN requirement_type_revision rt ON rt.workspace_id=v.workspace_id AND rt.requirement_revision_id=v.id "
                    + "LEFT JOIN content_type_revision ct ON ct.workspace_id=rt.workspace_id AND ct.type_code=rt.type_code AND ct.revision=rt.type_revision ";

    String REVISION_COLUMNS =
            "v.id, v.workspace_id, v.requirement_id, v.revision_no, v.title, v.type_code, v.quantity, v.required, v.deadline_at, "
                    + "v.acceptance_items::text AS acceptance_items, v.change_reason, v.created_by, v.created_at, "
                    + "ct.definition::text AS type_rule, m.match_fields::text AS match_fields, coalesce(m.exclusive,false) AS exclusive";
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

    /** 按工作空间与计划 ID 获取行级更新锁（FOR UPDATE），返回文本 ID，不存在时返回 null。 */
    @Select("SELECT id::text FROM planning_plan WHERE workspace_id = #{workspaceId} AND id = #{planId} FOR UPDATE")
    String lockPlan(@Param("workspaceId") UUID workspaceId, @Param("planId") UUID planId);

    /** 按工作空间与计划 ID 查询计划行。 */
    @Select("SELECT " + PLAN_COLUMNS + " FROM planning_plan WHERE workspace_id = #{workspaceId} AND id = #{planId}")
    PlanRow findPlan(@Param("workspaceId") UUID workspaceId, @Param("planId") UUID planId);

    /** 按工作空间、创建人与幂等请求键查询计划，用于请求重放。 */
    @Select(
            "SELECT "
                    + PLAN_COLUMNS
                    + " FROM planning_plan WHERE workspace_id = #{workspaceId} AND created_by = #{actorId} AND request_key = #{requestKey}")
    PlanRow findPlanByRequest(
            @Param("workspaceId") UUID workspaceId,
            @Param("actorId") UUID actorId,
            @Param("requestKey") UUID requestKey);

    /** 按创建时间与 ID 倒序分页查询工作空间内的计划。 */
    @Select(
            "SELECT "
                    + PLAN_COLUMNS
                    + " FROM planning_plan WHERE workspace_id = #{workspaceId} ORDER BY created_at DESC, id DESC LIMIT #{limit} OFFSET #{offset}")
    List<PlanRow> listPlans(
            @Param("workspaceId") UUID workspaceId, @Param("offset") long offset, @Param("limit") int limit);

    /** 插入内容准备计划。 */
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

    /** 以乐观锁更新计划内容与修订号；WHERE 使用 lockVersion - 1 匹配旧版本。 */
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

    /** 按工作空间、计划与需求 ID 查询需求稳定身份行。 */
    @Select(
            "SELECT " + REQUIREMENT_COLUMNS
                    + " FROM planning_requirement WHERE workspace_id = #{workspaceId} AND plan_id = #{planId} AND id = #{requirementId}")
    RequirementRow findRequirement(
            @Param("workspaceId") UUID workspaceId,
            @Param("planId") UUID planId,
            @Param("requirementId") UUID requirementId);

    /** 按工作空间、计划与稳定业务键查询需求，用于幂等识别。 */
    @Select(
            "SELECT "
                    + REQUIREMENT_COLUMNS
                    + " FROM planning_requirement WHERE workspace_id = #{workspaceId} AND plan_id = #{planId} AND stable_key = #{stableKey}")
    RequirementRow findRequirementByKey(
            @Param("workspaceId") UUID workspaceId, @Param("planId") UUID planId, @Param("stableKey") String stableKey);

    /** 按稳定键与 ID 升序查询计划的全部需求。 */
    @Select("SELECT "
            + REQUIREMENT_COLUMNS
            + " FROM planning_requirement WHERE workspace_id = #{workspaceId} AND plan_id = #{planId}"
            + " ORDER BY stable_key, id")
    List<RequirementRow> listRequirements(@Param("workspaceId") UUID workspaceId, @Param("planId") UUID planId);

    /** 联合查询需求及其当前修订快照，activeOnly 为真时仅返回 ACTIVE 需求。 */
    @Select(
            """
            <script>
            SELECT r.id, r.workspace_id, r.plan_id, r.stable_key, r.current_revision_no, r.status,
                   r.created_by AS requirement_created_by, r.created_at AS requirement_created_at,
                   r.updated_by AS requirement_updated_by, r.updated_at AS requirement_updated_at,
                   r.lock_version, v.id AS revision_id, v.revision_no,
                   ct.definition::text AS type_rule, m.match_fields::text AS match_fields, coalesce(m.exclusive,false) AS exclusive,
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
            LEFT JOIN requirement_matching m ON m.workspace_id=v.workspace_id AND m.revision_id=v.id
            """
                    + TYPE_JOIN
                    + """
            WHERE r.workspace_id = #{workspaceId} AND r.plan_id = #{planId}
              <if test="activeOnly">AND r.status = 'ACTIVE'</if>
            ORDER BY r.stable_key, r.id
            </script>
            """)
    List<RequirementSnapshotRow> listSnapshotRows(
            @Param("workspaceId") UUID workspaceId,
            @Param("planId") UUID planId,
            @Param("activeOnly") boolean activeOnly);

    /** 按工作空间、需求与修订号查询不可变需求修订。 */
    @Select(
            "SELECT "
                    + REVISION_COLUMNS
                    + " FROM planning_requirement_revision v LEFT JOIN requirement_matching m ON m.workspace_id=v.workspace_id AND m.revision_id=v.id "
                    + TYPE_JOIN
                    + " WHERE v.workspace_id = #{workspaceId} AND v.requirement_id = #{requirementId} AND v.revision_no = #{revisionNo}")
    RequirementRevisionRow findRevision(
            @Param("workspaceId") UUID workspaceId,
            @Param("requirementId") UUID requirementId,
            @Param("revisionNo") int revisionNo);

    /** 插入需求稳定身份行。 */
    @Insert(
            """
            INSERT INTO planning_requirement (id, workspace_id, plan_id, stable_key, current_revision_no, status,
                created_by, created_at, updated_by, updated_at, lock_version)
            VALUES (#{id}, #{workspaceId}, #{planId}, #{stableKey}, #{currentRevisionNo}, #{status},
                #{createdBy}, #{createdAt}, #{updatedBy}, #{updatedAt}, #{lockVersion})
            """)
    int insertRequirement(RequirementRow requirement);

    /** 插入需求修订，验收项 JSON 以文本 CAST 写入。 */
    @Insert(
            """
            INSERT INTO planning_requirement_revision (id, workspace_id, requirement_id, revision_no, title, type_code,
                quantity, required, deadline_at, acceptance_items, change_reason, created_by, created_at)
            VALUES (#{id}, #{workspaceId}, #{requirementId}, #{revisionNo}, #{title}, #{typeCode}, #{quantity},
                #{required}, #{deadlineAt}, CAST(#{acceptanceItems} AS jsonb), #{changeReason}, #{createdBy}, #{createdAt})
            """)
    int insertRevision(RequirementRevisionRow revision);

    /** 仅为设置了字段或独占的修订追加规则，复用修订行内的空间和修订标识。 */
    @Insert(
            "INSERT INTO requirement_matching (workspace_id,revision_id,match_fields,exclusive) VALUES (#{workspaceId},#{id},CAST(#{matchFields} AS jsonb),#{exclusive})")
    int insertMatching(RequirementRevisionRow revision);

    /** 绑定本次修订的精确类型版本，后续派单不会漂移到新配置。 */
    @Insert(
            "INSERT INTO requirement_type_revision(workspace_id,requirement_revision_id,type_code,type_revision) VALUES(#{row.workspaceId},#{row.id},#{row.typeCode},#{revision})")
    void bindType(@Param("row") RequirementRevisionRow row, @Param("revision") int revision);

    /** 以乐观锁更新需求当前修订号与状态；WHERE 使用 lockVersion - 1 匹配旧版本。 */
    @Update(
            """
            UPDATE planning_requirement SET current_revision_no = #{currentRevisionNo}, status = #{status},
                updated_by = #{updatedBy}, updated_at = #{updatedAt}, lock_version = #{lockVersion}
            WHERE workspace_id = #{workspaceId} AND plan_id = #{planId} AND id = #{id}
              AND lock_version = #{lockVersion} - 1
            """)
    int updateRequirement(RequirementRow requirement);

    /** 统计计划下状态为 ACTIVE 的需求数量。 */
    @Select(
            "SELECT count(*) FROM planning_requirement WHERE workspace_id = #{workspaceId} AND plan_id = #{planId} AND status = 'ACTIVE'")
    int activeRequirementCount(@Param("workspaceId") UUID workspaceId, @Param("planId") UUID planId);

    /** 按工作空间、计划与批次 ID 查询覆盖计算批次。 */
    @Select("SELECT " + RUN_COLUMNS
            + " FROM coverage_run WHERE workspace_id = #{workspaceId} AND plan_id = #{planId} AND id = #{runId}")
    CoverageRunRow findRun(
            @Param("workspaceId") UUID workspaceId, @Param("planId") UUID planId, @Param("runId") UUID runId);

    /** 按工作空间、创建人与幂等请求键查询覆盖计算批次。 */
    @Select(
            "SELECT "
                    + RUN_COLUMNS
                    + " FROM coverage_run WHERE workspace_id = #{workspaceId} AND created_by = #{actorId} AND request_key = #{requestKey}")
    CoverageRunRow findRunByRequest(
            @Param("workspaceId") UUID workspaceId,
            @Param("actorId") UUID actorId,
            @Param("requestKey") UUID requestKey);

    /** 查询计划最近一次状态为 COMPLETED 的覆盖计算批次。 */
    @Select("SELECT "
            + RUN_COLUMNS
            + " FROM coverage_run WHERE workspace_id = #{workspaceId} AND plan_id = #{planId} AND status = 'COMPLETED'"
            + " ORDER BY run_number DESC LIMIT 1")
    CoverageRunRow latestRun(@Param("workspaceId") UUID workspaceId, @Param("planId") UUID planId);

    /** 按批次号倒序分页查询计划的覆盖计算批次。 */
    @Select("SELECT "
            + RUN_COLUMNS
            + " FROM coverage_run WHERE workspace_id = #{workspaceId} AND plan_id = #{planId}"
            + " ORDER BY run_number DESC LIMIT #{limit} OFFSET #{offset}")
    List<CoverageRunRow> listRuns(
            @Param("workspaceId") UUID workspaceId,
            @Param("planId") UUID planId,
            @Param("offset") long offset,
            @Param("limit") int limit);

    /** 计算计划下一个覆盖批次号，即当前最大批次号加一。 */
    @Select(
            "SELECT coalesce(max(run_number), 0) + 1 FROM coverage_run WHERE workspace_id = #{workspaceId} AND plan_id = #{planId}")
    int nextRunNumber(@Param("workspaceId") UUID workspaceId, @Param("planId") UUID planId);

    /** 插入覆盖计算批次，水印、摘要与计划快照等 JSON 字段以文本 CAST 写入。 */
    @Insert(
            """
            INSERT INTO coverage_run (id, workspace_id, plan_id, plan_revision_no, run_number, rules_version, as_of,
                input_watermark, channel_readiness_status, summary, plan_snapshot, request_key, status, created_by, created_at)
            VALUES (#{id}, #{workspaceId}, #{planId}, #{planRevisionNo}, #{runNumber}, #{rulesVersion}, #{asOf},
                CAST(#{inputWatermark} AS jsonb), #{channelReadinessStatus}, CAST(#{summary} AS jsonb),
                CAST(#{planSnapshot} AS jsonb), #{requestKey}, #{status}, #{createdBy}, #{createdAt})
            """)
    int insertRun(CoverageRunRow run);

    /** 插入覆盖需求结果行，排除项与选中版本/资产列表以 JSONB 写入。 */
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

    /** 按稳定键与 ID 升序查询批次内全部覆盖需求结果行。 */
    @Select("SELECT "
            + LINE_COLUMNS
            + " FROM coverage_line WHERE workspace_id = #{workspaceId} AND run_id = #{runId} ORDER BY stable_key, id")
    List<CoverageLineRow> listLines(@Param("workspaceId") UUID workspaceId, @Param("runId") UUID runId);

    /** 按工作空间与缺口 ID 查询持续缺口。 */
    @Select("SELECT " + GAP_COLUMNS + " FROM gap WHERE workspace_id = #{workspaceId} AND id = #{gapId}")
    GapRow findGap(@Param("workspaceId") UUID workspaceId, @Param("gapId") UUID gapId);

    /** 按工作空间与缺口 ID 获取行级更新锁（FOR UPDATE），返回文本 ID，不存在时返回 null。 */
    @Select("SELECT id::text FROM gap WHERE workspace_id = #{workspaceId} AND id = #{gapId} FOR UPDATE")
    String lockGap(@Param("workspaceId") UUID workspaceId, @Param("gapId") UUID gapId);

    /** 按工作空间、计划、需求与受众联合定位缺口，用于合并同键缺口。 */
    @Select("SELECT "
            + GAP_COLUMNS
            + " FROM gap WHERE workspace_id = #{workspaceId} AND plan_id = #{planId}"
            + " AND requirement_id = #{requirementId} AND audience = #{audience}")
    GapRow findGapByKey(
            @Param("workspaceId") UUID workspaceId,
            @Param("planId") UUID planId,
            @Param("requirementId") UUID requirementId,
            @Param("audience") String audience);

    /** 按状态（OPEN 优先）、缺口数量倒序、稳定键与 ID 分页查询计划缺口。 */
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

    /** 按稳定键与 ID 升序查询计划下状态为 OPEN 的缺口。 */
    @Select("SELECT "
            + GAP_COLUMNS
            + " FROM gap WHERE workspace_id = #{workspaceId} AND plan_id = #{planId} AND status = 'OPEN'"
            + " ORDER BY stable_key, id")
    List<GapRow> listOpenGaps(@Param("workspaceId") UUID workspaceId, @Param("planId") UUID planId);

    /** 插入持续缺口记录。 */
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

    /** 以乐观锁更新缺口数量与状态；WHERE 使用 lockVersion - 1 匹配旧版本。 */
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
