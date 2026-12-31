package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.application.port.out.feedback.FeedbackRepository;
import com.contentaiops.platform.infrastructure.persistence.entity.FeedbackRows;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface FeedbackMapper {
    /** 按工作空间与反馈 ID 查询反馈记录，防止跨租户读取。 */
    @Select(
            """
            SELECT * FROM feedback
            WHERE workspace_id = #{workspaceId} AND id = #{feedbackId}
            """)
    FeedbackRows.FeedbackRow find(@Param("workspaceId") UUID workspaceId, @Param("feedbackId") UUID feedbackId);

    /** 按工作空间、反馈人与幂等请求键查询反馈，用于请求重放。 */
    @Select(
            """
            SELECT * FROM feedback
            WHERE workspace_id = #{workspaceId} AND reporter_id = #{reporterId}
              AND request_key = #{requestKey}
            """)
    FeedbackRows.FeedbackRow findByRequest(
            @Param("workspaceId") UUID workspaceId,
            @Param("reporterId") UUID reporterId,
            @Param("requestKey") UUID requestKey);

    /** 统一授权和筛选条件，关键词中的百分号与下划线按字面匹配。 */
    String SCOPE =
            """
            WHERE workspace_id = #{filter.workspaceId}
              <if test="filter.reporterId != null">AND reporter_id = #{filter.reporterId}</if>
              <if test="filter.status != null">AND status = #{filter.status}</if>
              <if test="filter.pending">AND status IN ('OPEN', 'TRIAGED', 'ACTIONED')</if>
              <if test="filter.linked != null">AND (claim_id IS NOT NULL) = #{filter.linked}</if>
              <if test="filter.since != null">AND created_at >= #{filter.since}</if>
              <if test="filter.until != null">AND created_at &lt; #{filter.until}</if>
              <if test="filter.scenario != null">AND scenario = #{filter.scenario}</if>
              <if test="filter.keyword != null">
                AND EXISTS (SELECT FROM unnest(ARRAY[scenario, content, asset_id::text, asset_version_id::text,
                            release_id::text, claim_id::text]) AS field(value)
                            WHERE strpos(lower(field.value), lower(#{filter.keyword})) > 0)
              </if>
            """;

    /** 按更新时间倒序、ID 升序稳定分页。 */
    @Select(
            "<script> SELECT * FROM feedback " + SCOPE
                    + """
            ORDER BY updated_at DESC, id
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<FeedbackRows.FeedbackRow> list(
            @Param("filter") FeedbackRepository.Filter filter, @Param("offset") long offset, @Param("limit") int limit);

    /** 同频场景沿用明细中首次出现的顺序，避免前五名随查询变化。 */
    @Select(
            """
            <script>
            WITH scoped AS (
                SELECT (created_at AT TIME ZONE #{zone})::date AS day, status, scenario,
                       row_number() OVER (ORDER BY updated_at DESC, id) AS position
                FROM feedback
            """
                    + SCOPE
                    + """
            ), ranked AS (
                SELECT scenario, count(*) AS amount, min(position) AS first_seen
                FROM scoped GROUP BY scenario ORDER BY amount DESC, first_seen LIMIT 5
            ), groups AS (
                SELECT 'day' AS dimension, day::text AS label, count(*) AS amount, NULL::bigint AS first_seen
                FROM scoped GROUP BY day
                UNION ALL SELECT 'status', status, count(*), NULL FROM scoped GROUP BY status
                UNION ALL SELECT 'scenario', scenario, amount, first_seen FROM ranked
            )
            SELECT dimension, label, amount FROM groups ORDER BY amount DESC, first_seen
            </script>
            """)
    List<FeedbackRepository.Group> aggregate(
            @Param("filter") FeedbackRepository.Filter filter, @Param("zone") String zone);

    /** 新增反馈记录及其状态、幂等请求键与乐观锁版本号。 */
    @Insert(
            """
            INSERT INTO feedback
                (id, workspace_id, asset_id, asset_version_id, release_id, claim_id, scenario,
                 content, reporter_id, status, resolution, request_key, created_at,
                 updated_by, updated_at, closed_at, lock_version)
            VALUES
                (#{id}, #{workspaceId}, #{assetId}, #{assetVersionId}, #{releaseId}, #{claimId},
                 #{scenario}, #{content}, #{reporterId}, #{status}, #{resolution}, #{requestKey},
                 #{createdAt}, #{updatedBy}, #{updatedAt}, #{closedAt}, #{lockVersion})
            """)
    int insert(FeedbackRows.FeedbackRow row);

    /** 以乐观锁更新反馈状态、处置结果与关闭时间；WHERE 使用 lockVersion - 1 匹配旧版本。 */
    @Update(
            """
            UPDATE feedback
            SET status = #{status}, resolution = #{resolution}, updated_by = #{updatedBy},
                updated_at = #{updatedAt}, closed_at = #{closedAt}, lock_version = #{lockVersion}
            WHERE workspace_id = #{workspaceId} AND id = #{id} AND lock_version = #{lockVersion} - 1
            """)
    int update(FeedbackRows.FeedbackRow row);

    /** 追加反馈关联的后续行动记录。 */
    @Insert(
            """
            INSERT INTO feedback_action
                (id, workspace_id, feedback_id, action_type, summary, target_asset_id,
                 plan_id, requirement_id, created_by, created_at)
            VALUES
                (#{id}, #{workspaceId}, #{feedbackId}, #{actionType}, #{summary}, #{targetAssetId},
                 #{planId}, #{requirementId}, #{createdBy}, #{createdAt})
            """)
    int insertAction(FeedbackRows.FeedbackActionRow row);

    /** 按创建时间与 ID 升序查询反馈的全部后续行动。 */
    @Select(
            """
            SELECT * FROM feedback_action
            WHERE workspace_id = #{workspaceId} AND feedback_id = #{feedbackId}
            ORDER BY created_at, id
            """)
    List<FeedbackRows.FeedbackActionRow> listActions(
            @Param("workspaceId") UUID workspaceId, @Param("feedbackId") UUID feedbackId);

    /** 追加反馈时间线事件。 */
    @Insert(
            """
            INSERT INTO feedback_event
                (id, workspace_id, feedback_id, actor_id, event_type, detail, created_at)
            VALUES
                (#{id}, #{workspaceId}, #{feedbackId}, #{actorId}, #{eventType}, #{detail}, #{createdAt})
            """)
    int appendEvent(FeedbackRows.FeedbackEventRow row);

    /** 按创建时间与 ID 升序查询反馈的全部时间线事件。 */
    @Select(
            """
            SELECT * FROM feedback_event
            WHERE workspace_id = #{workspaceId} AND feedback_id = #{feedbackId}
            ORDER BY created_at, id
            """)
    List<FeedbackRows.FeedbackEventRow> listEvents(
            @Param("workspaceId") UUID workspaceId, @Param("feedbackId") UUID feedbackId);
}
