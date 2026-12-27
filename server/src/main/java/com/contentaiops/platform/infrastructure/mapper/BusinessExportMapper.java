package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.domain.export.BusinessSection;
import com.contentaiops.platform.infrastructure.persistence.entity.BusinessExportRows;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.ResultType;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.SelectProvider;
import org.apache.ibatis.session.ResultHandler;

@Mapper
public interface BusinessExportMapper {
    /** 资产范围遵循归属与指派，暂存素材不进入业务导出。 */
    String ASSET_SCOPE = "(" + " " + AssetMapper.HIDE_STAGING + " AND (CAST(#{actorId} AS uuid) IS NULL OR "
            + AssetMapper.VISIBLE + "))";
    /** 文件授权与有效性来自同一条关联，独立合法复用保留。 */
    String FILE_SCOPE = "a.status <> 'WITHDRAWN' AND ("
            + "(NOT EXISTS (SELECT 1 FROM asset_version_file vf JOIN asset_version v ON v.workspace_id=vf.workspace_id AND v.id=vf.version_id WHERE vf.workspace_id=af.workspace_id AND vf.file_id=f.id AND v.asset_id=a.id) AND (CAST(#{actorId} AS uuid) IS NULL OR af.created_by=CAST(#{actorId} AS text)))"
            + " OR EXISTS (SELECT 1 FROM asset_version_file vf JOIN asset_version v ON v.workspace_id=vf.workspace_id AND v.id=vf.version_id WHERE vf.workspace_id=af.workspace_id AND vf.file_id=f.id AND v.asset_id=a.id AND "
            + AssetFileMapper.ACTIVE_VERSION
            + " AND (CAST(#{actorId} AS uuid) IS NULL OR v.created_by=#{actorId} OR v.reviewer_id=#{actorId})))";

    /** 按工作空间统计成员、资产、版本、可导出文件对象及计划、发布、领取、反馈和审计事件数量。 */
    @Select(
            """
            SELECT
              (SELECT count(*) FROM membership WHERE workspace_id = #{workspaceId}) AS members,
              (SELECT count(*) FROM asset a WHERE workspace_id = #{workspaceId} AND """
                    + ASSET_SCOPE
                    + """
) AS assets,
              (SELECT count(*) FROM asset_version v WHERE workspace_id = #{workspaceId} AND (CAST(#{actorId} AS uuid) IS NULL OR v.created_by = #{actorId} OR v.reviewer_id = #{actorId})) AS asset_versions,
              (SELECT count(*) FROM file_object f
               WHERE f.workspace_id = #{workspaceId}
                 AND EXISTS (
                   SELECT 1
                   FROM asset_file af
                   JOIN asset a ON a.workspace_id = af.workspace_id AND a.id = af.asset_id
                   WHERE af.workspace_id = f.workspace_id
                     AND af.file_object_id = f.id
                  AND """
                    + " " + FILE_SCOPE
                    + """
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
              (SELECT count(*) FROM feedback WHERE workspace_id = #{workspaceId} AND (CAST(#{actorId} AS uuid) IS NULL OR reporter_id = #{actorId})) AS feedbacks,
              (SELECT count(*) FROM audit_event WHERE workspace_id = #{workspaceId}) AS audit_events
            """)
    BusinessExportRows.CountRow counts(@Param("workspaceId") UUID workspaceId, @Param("actorId") UUID actorId);

    /** 摘要与明细共用文件有效性、受派范围与暂存排除条件。 */
    String FILES =
            """
            FROM file_object f
            WHERE f.workspace_id = #{workspaceId}
              AND EXISTS (
                SELECT 1
                FROM asset_file af
                JOIN asset a ON a.workspace_id = af.workspace_id AND a.id = af.asset_id
                WHERE af.workspace_id = f.workspace_id
                  AND af.file_object_id = f.id
                  AND """
                    + " " + FILE_SCOPE
                    + """
                  AND NOT EXISTS (
                    SELECT 1 FROM work_order wo
                    WHERE wo.workspace_id = a.workspace_id
                      AND wo.staging_asset_id = a.id
                      AND NOT (wo.path IN ('CREATE','SOURCE') AND wo.status = 'PUBLISHED')
                  )
              )
            """;

    /** 按创建时间与 ID 分页查询可导出文件对象清单，排除仍处于未完成暂存制作单流程中的文件。 */
    @Select(
            """
            SELECT f.id AS file_id, f.original_name, f.size_bytes, f.mime_type, f.sha256,
                   f.upload_status, f.security_status
            """
                    + FILES
                    + """
            ORDER BY f.created_at, f.id
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<BusinessExportRows.FileRow> fileManifest(
            @Param("workspaceId") UUID workspaceId,
            @Param("actorId") UUID actorId,
            @Param("offset") long offset,
            @Param("limit") int limit);

    /** 按游标逐行交付白名单字段，避免全空间数据同时驻留内存。 */
    @SelectProvider(type = BusinessDetailSql.class, method = "select")
    @Options(fetchSize = 250)
    @ResultType(String.class)
    void details(
            @Param("section") BusinessSection section,
            @Param("workspaceId") UUID workspaceId,
            @Param("actorId") UUID actorId,
            @Param("readScope") String readScope,
            ResultHandler<String> handler);
}
