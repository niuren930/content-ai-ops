package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.infrastructure.persistence.entity.BusinessExportRows;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface BusinessExportMapper {
    /** 按工作空间统计成员、资产、版本、可导出文件对象及计划、发布、领取、反馈和审计事件数量。 */
    @Select(
            """
            SELECT
              (SELECT count(*) FROM membership WHERE workspace_id = #{workspaceId}) AS members,
              (SELECT count(*) FROM asset WHERE workspace_id = #{workspaceId}) AS assets,
              (SELECT count(*) FROM asset_version WHERE workspace_id = #{workspaceId}) AS asset_versions,
              (SELECT count(*) FROM file_object f
               WHERE f.workspace_id = #{workspaceId}
                 AND EXISTS (
                   SELECT 1
                   FROM asset_file af
                   JOIN asset a ON a.workspace_id = af.workspace_id AND a.id = af.asset_id
                   WHERE af.workspace_id = f.workspace_id
                     AND af.file_object_id = f.id
                     AND NOT EXISTS (
                       SELECT 1 FROM work_order wo
                       WHERE wo.workspace_id = a.workspace_id
                         AND wo.staging_asset_id = a.id
                         AND NOT (wo.path IN ('CREATE','SOURCE') AND wo.status = 'PUBLISHED')
                     )
                 )) AS content_files,
              (SELECT count(*) FROM planning_plan WHERE workspace_id = #{workspaceId}) AS plans,
              (SELECT count(*) FROM content_release WHERE workspace_id = #{workspaceId}) AS releases,
              (SELECT count(*) FROM content_claim WHERE workspace_id = #{workspaceId}) AS claims,
              (SELECT count(*) FROM feedback WHERE workspace_id = #{workspaceId}) AS feedbacks,
              (SELECT count(*) FROM audit_event WHERE workspace_id = #{workspaceId}) AS audit_events
            """)
    BusinessExportRows.CountRow counts(@Param("workspaceId") UUID workspaceId);

    /** 按创建时间与 ID 分页查询可导出文件对象清单，排除仍处于未完成暂存制作单流程中的文件。 */
    @Select(
            """
            SELECT f.id AS file_id, f.original_name, f.size_bytes, f.mime_type, f.sha256,
                   f.upload_status, f.security_status
            FROM file_object f
            WHERE f.workspace_id = #{workspaceId}
              AND EXISTS (
                SELECT 1
                FROM asset_file af
                JOIN asset a ON a.workspace_id = af.workspace_id AND a.id = af.asset_id
                WHERE af.workspace_id = f.workspace_id
                  AND af.file_object_id = f.id
                  AND NOT EXISTS (
                    SELECT 1 FROM work_order wo
                    WHERE wo.workspace_id = a.workspace_id
                      AND wo.staging_asset_id = a.id
                      AND NOT (wo.path IN ('CREATE','SOURCE') AND wo.status = 'PUBLISHED')
                  )
              )
            ORDER BY f.created_at, f.id
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<BusinessExportRows.FileRow> fileManifest(
            @Param("workspaceId") UUID workspaceId, @Param("offset") long offset, @Param("limit") int limit);
}
