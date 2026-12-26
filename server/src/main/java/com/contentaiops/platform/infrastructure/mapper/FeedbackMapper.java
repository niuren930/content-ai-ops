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
    @Select(
            """
            SELECT * FROM feedback
            WHERE workspace_id = #{workspaceId} AND id = #{feedbackId}
            """)
    FeedbackRows.FeedbackRow find(@Param("workspaceId") UUID workspaceId, @Param("feedbackId") UUID feedbackId);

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

    @Update(
            """
            UPDATE feedback
            SET status = #{status}, resolution = #{resolution}, updated_by = #{updatedBy},
                updated_at = #{updatedAt}, closed_at = #{closedAt}, lock_version = #{lockVersion}
            WHERE workspace_id = #{workspaceId} AND id = #{id} AND lock_version = #{lockVersion} - 1
            """)
    int update(FeedbackRows.FeedbackRow row);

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

    @Select(
            """
            SELECT * FROM feedback_action
            WHERE workspace_id = #{workspaceId} AND feedback_id = #{feedbackId}
            ORDER BY created_at, id
            """)
    List<FeedbackRows.FeedbackActionRow> listActions(
            @Param("workspaceId") UUID workspaceId, @Param("feedbackId") UUID feedbackId);

    @Insert(
            """
            INSERT INTO feedback_event
                (id, workspace_id, feedback_id, actor_id, event_type, detail, created_at)
            VALUES
                (#{id}, #{workspaceId}, #{feedbackId}, #{actorId}, #{eventType}, #{detail}, #{createdAt})
            """)
    int appendEvent(FeedbackRows.FeedbackEventRow row);

    @Select(
            """
            SELECT * FROM feedback_event
            WHERE workspace_id = #{workspaceId} AND feedback_id = #{feedbackId}
            ORDER BY created_at, id
            """)
    List<FeedbackRows.FeedbackEventRow> listEvents(
            @Param("workspaceId") UUID workspaceId, @Param("feedbackId") UUID feedbackId);
}
