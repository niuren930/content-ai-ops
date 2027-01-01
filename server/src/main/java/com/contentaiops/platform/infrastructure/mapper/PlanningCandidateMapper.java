package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.infrastructure.persistence.entity.PlanningCandidateRow;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface PlanningCandidateMapper {
    /** 查询工作空间内全部资产及其当前或最新版本的候选投影，汇总文件数量、安全状态与逻辑摘要，供覆盖计算使用。 */
    @Select(
            """
            SELECT a.id AS asset_id,
                   a.title AS asset_title,
                   a.status AS asset_status,
                   v.id AS version_id,
                   (a.current_version_id IS NOT NULL AND a.current_version_id = v.id) AS current_version,
                   v.status AS version_status,
                   v.license_status AS license_status,
                   v.content::text AS content, v.publication::text AS publication,
                   coalesce(f.logical_digest, '') AS logical_digest,
                   (v.id IS NOT NULL AND coalesce(f.file_count, 0) > 0 AND coalesce(f.unsafe_count, 0) = 0) AS files_safe,
                   v.created_at AS version_created_at
            FROM asset a
            LEFT JOIN asset_version v
              ON v.workspace_id = a.workspace_id
             AND v.id = coalesce(
                    a.current_version_id,
                    (SELECT latest.id
                     FROM asset_version latest
                     WHERE latest.workspace_id = a.workspace_id
                       AND latest.asset_id = a.id
                     ORDER BY latest.version_number DESC
                     LIMIT 1))
            LEFT JOIN LATERAL (
                SELECT count(*) AS file_count,
                       count(*) FILTER (WHERE fo.security_status <> 'CLEAN' OR fo.upload_status <> 'IMPORTED' OR fo.lifecycle_status != 'ACTIVE') AS unsafe_count,
                       coalesce(string_agg(fo.sha256, '|' ORDER BY fo.sha256), '') AS logical_digest
                FROM asset_version_file avf
                JOIN file_object fo
                  ON fo.workspace_id = avf.workspace_id
                 AND fo.id = avf.file_id
                WHERE avf.workspace_id = v.workspace_id
                  AND avf.version_id = v.id
            ) f ON true
            WHERE a.workspace_id = #{workspaceId}
            ORDER BY a.id
            """)
    List<PlanningCandidateRow> list(@Param("workspaceId") UUID workspaceId);
    /** 查询清单指定的版本并绑定真实所属资产，避免多资产候选交叉匹配导致整包数量误判。 */
    @Select(
            """
            <script>
            SELECT a.id AS asset_id,
                   a.title AS asset_title,
                   a.status AS asset_status,
                   v.id AS version_id,
                   true AS current_version,
                   v.status AS version_status,
                   v.license_status AS license_status,
                   v.content::text AS content, v.publication::text AS publication,
                   coalesce(f.logical_digest, '') AS logical_digest,
                   (v.id IS NOT NULL AND coalesce(f.file_count, 0) > 0 AND coalesce(f.unsafe_count, 0) = 0) AS files_safe,
                   v.created_at AS version_created_at
            FROM asset a
            LEFT JOIN asset_version v
              ON v.workspace_id = a.workspace_id
             AND v.asset_id = a.id
             AND v.id IN
             <foreach collection="versionIds" item="versionId" open="(" separator="," close=")">#{versionId}</foreach>
            LEFT JOIN LATERAL (
                SELECT count(*) AS file_count,
                       count(*) FILTER (WHERE fo.security_status != 'CLEAN' OR fo.upload_status != 'IMPORTED' OR fo.lifecycle_status != 'ACTIVE') AS unsafe_count,
                       coalesce(string_agg(fo.sha256, '|' ORDER BY fo.sha256), '') AS logical_digest
                FROM asset_version_file avf
                JOIN file_object fo
                  ON fo.workspace_id = avf.workspace_id
                 AND fo.id = avf.file_id
                WHERE avf.workspace_id = v.workspace_id
                  AND avf.version_id = v.id
            ) f ON true
            WHERE a.workspace_id = #{workspaceId}
            ORDER BY a.id
            </script>
            """)
    List<PlanningCandidateRow> forVersions(
            @Param("workspaceId") UUID workspaceId, @Param("versionIds") java.util.Set<UUID> versionIds);
}
