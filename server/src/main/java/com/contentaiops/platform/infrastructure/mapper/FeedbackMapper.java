package com.contentaiops.platform.infrastructure.mapper;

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

    /** 按工作空间分页查询反馈，可按反馈人和状态过滤，结果按更新时间倒序、ID 升序排列。 */
    @Select(
            """
            <script>
            SELECT * FROM feedback
            WHERE workspace_id = #{workspaceId}
              <if test="reporterId != null">AND reporter_id = #{reporterId}</if>
              <if test="status != null">AND status = #{status}</if>
            ORDER BY updated_at DESC, id
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<FeedbackRows.FeedbackRow> list(
            @Param("workspaceId") UUID workspaceId,
            @Param("reporterId") UUID reporterId,
            @Param("status") String status,
            @Param("offset") long offset,
            @Param("limit") int limit);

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
