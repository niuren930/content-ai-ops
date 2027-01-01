package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.domain.planning.DeadlineSnapshot;
import java.util.*;
import org.apache.ibatis.annotations.*;

/** 覆盖输入水位、不可变需求分母与截止前证据留档。 */
@Mapper
public interface PlanningHistoryMapper {
    /** 仅追加一个批次的结果，不覆盖已经确认的证据。 */
    @Insert("INSERT INTO industry_snapshot(workspace_id,run_id,payload) VALUES(#{ws},#{run},CAST(#{payload} AS jsonb))")
    void saveInsights(@Param("ws") UUID ws, @Param("run") UUID run, @Param("payload") String payload);
    /** 批次与空间共同定位，避免通过猜测标识跨空间读取。 */
    @Select("SELECT payload::text FROM industry_snapshot WHERE workspace_id=#{ws} AND run_id=#{run}")
    String insights(@Param("ws") UUID ws, @Param("run") UUID run);

    /** 查询当前已提交的资格变更序号。 */
    @Select("SELECT coalesce(max(id),0) FROM qualification_change WHERE workspace_id=#{workspaceId}")
    long epoch(@Param("workspaceId") UUID workspaceId);

    /** 首次插入稳定需求基线，修订或重复计算不能覆盖历史分母。 */
    @Insert(
            """
        INSERT INTO coverage_deadline_snapshot(workspace_id,plan_id,requirement_id,requirement_revision_id,
            stable_key,required_quantity,deadline_at,after_baseline)
        SELECT r.workspace_id,r.plan_id,r.id,v.id,r.stable_key,v.quantity,v.deadline_at,#{afterBaseline}
        FROM planning_requirement r JOIN planning_requirement_revision v
          ON v.workspace_id=r.workspace_id AND v.requirement_id=r.id AND v.revision_no=r.current_revision_no
        WHERE r.workspace_id=#{workspaceId} AND r.plan_id=#{planId} AND r.status='ACTIVE' AND v.required
        ON CONFLICT DO NOTHING
        """)
    void register(
            @Param("workspaceId") UUID workspaceId,
            @Param("planId") UUID planId,
            @Param("afterBaseline") boolean afterBaseline);

    /** 仅使用截止前且输入资格一直未变的批次，证据缺失与规则不一致均保留待核验。 */
    @Update(
            """
        UPDATE coverage_deadline_snapshot d SET
            status=CASE WHEN e.run_id IS NULL THEN 'UNVERIFIED' ELSE 'VERIFIED' END,
            ready_quantity=e.ready_quantity,evidence_run_id=e.run_id,frozen_at=clock_timestamp()
        FROM (
          SELECT ds.requirement_id, proof.run_id, proof.ready_quantity
          FROM coverage_deadline_snapshot ds
          LEFT JOIN LATERAL (
            SELECT cr.id AS run_id,cl.ready_quantity FROM coverage_run cr JOIN coverage_line cl
              ON cl.workspace_id=cr.workspace_id AND cl.run_id=cr.id
            WHERE cr.workspace_id=ds.workspace_id AND cr.plan_id=ds.plan_id
              AND cl.requirement_revision_id=ds.requirement_revision_id AND cr.as_of < ds.deadline_at
              AND cr.rules_version=#{rulesVersion} AND jsonb_exists(cr.input_watermark, 'inputEpoch')
              AND NOT EXISTS(SELECT 1 FROM qualification_change qc
                WHERE qc.workspace_id=ds.workspace_id AND qc.id > (cr.input_watermark->>'inputEpoch')::bigint
                  AND qc.changed_at < ds.deadline_at)
              AND NOT EXISTS(SELECT 1 FROM content_release rel JOIN release_revision rev
                ON rev.workspace_id=rel.workspace_id AND rev.release_id=rel.id AND rev.revision_no=rel.current_revision_no
                WHERE rel.workspace_id=ds.workspace_id AND rel.plan_id=ds.plan_id
                  AND rev.open_until > cr.as_of AND rev.open_until < ds.deadline_at)
            ORDER BY cr.run_number DESC LIMIT 1
          ) proof ON true
          WHERE ds.workspace_id=#{workspaceId} AND ds.plan_id=#{planId} AND ds.status='PENDING'
            AND ds.deadline_at <= clock_timestamp()
        ) e
        WHERE d.workspace_id=#{workspaceId} AND d.plan_id=#{planId} AND d.requirement_id=e.requirement_id AND d.status='PENDING'
        """)
    void freeze(
            @Param("workspaceId") UUID workspaceId,
            @Param("planId") UUID planId,
            @Param("rulesVersion") String rulesVersion);

    /** 读取冻结需求与履约结果，不对迟到证据进行回填。 */
    @Select(
            "SELECT requirement_id,requirement_revision_id,stable_key,required_quantity,deadline_at,after_baseline,status,ready_quantity,evidence_run_id,frozen_at FROM coverage_deadline_snapshot WHERE workspace_id=#{workspaceId} AND plan_id=#{planId} ORDER BY deadline_at,stable_key")
    List<DeadlineSnapshot> deadlines(@Param("workspaceId") UUID workspaceId, @Param("planId") UUID planId);
}
