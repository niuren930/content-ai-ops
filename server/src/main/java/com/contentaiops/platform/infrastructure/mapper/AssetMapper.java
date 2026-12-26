package com.contentaiops.platform.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.AssetEntity;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface AssetMapper extends BaseMapper<AssetEntity> {
    String OWNED = "a.created_by = CAST(#{actorId} AS text)";
    String HIDE_STAGING = "NOT EXISTS (SELECT 1 FROM work_order wo WHERE wo.workspace_id = a.workspace_id"
            + " AND wo.staging_asset_id = a.id"
            + " AND NOT (wo.path IN ('CREATE','SOURCE') AND wo.status = 'PUBLISHED'))";
    String VISIBLE = "(" + OWNED
            + " OR EXISTS (SELECT 1 FROM asset_file af WHERE af.workspace_id = a.workspace_id AND af.asset_id = a.id AND af.created_by = CAST(#{actorId} AS text))"
            + " OR EXISTS (SELECT 1 FROM asset_version v WHERE v.workspace_id = a.workspace_id AND v.asset_id = a.id AND (v.created_by = #{actorId} OR v.reviewer_id = #{actorId})))";

    /** 仅当资产尚未记录创建人时写入创建人标识。 */
    @Update(
            "UPDATE asset SET created_by = CAST(#{actorId} AS text) WHERE workspace_id = #{workspaceId} AND id = #{assetId} AND created_by IS NULL")
    int recordCreator(
            @Param("workspaceId") UUID workspaceId, @Param("assetId") UUID assetId, @Param("actorId") UUID actorId);

    /** 使用指定操作人覆盖资产创建人标识。 */
    @Update(
            "UPDATE asset SET created_by = CAST(#{actorId} AS text) WHERE workspace_id = #{workspaceId} AND id = #{assetId}")
    int replaceCreator(
            @Param("workspaceId") UUID workspaceId, @Param("assetId") UUID assetId, @Param("actorId") UUID actorId);

    /** 清空资产创建人标识。 */
    @Update("UPDATE asset SET created_by = NULL WHERE workspace_id = #{workspaceId} AND id = #{assetId}")
    int clearCreator(@Param("workspaceId") UUID workspaceId, @Param("assetId") UUID assetId);

    /** 判断资产是否对操作人可见：资产创建人、关联文件创建人或版本创建/审核人之一。 */
    @Select("SELECT EXISTS (SELECT 1 FROM asset a WHERE a.workspace_id = #{workspaceId} AND a.id = #{assetId} AND "
            + VISIBLE + ")")
    boolean visible(
            @Param("workspaceId") UUID workspaceId, @Param("assetId") UUID assetId, @Param("actorId") UUID actorId);

    /** 判断操作人是否为资产创建人。 */
    @Select("SELECT EXISTS (SELECT 1 FROM asset a WHERE a.workspace_id = #{workspaceId} AND a.id = #{assetId} AND "
            + OWNED + ")")
    boolean owned(
            @Param("workspaceId") UUID workspaceId, @Param("assetId") UUID assetId, @Param("actorId") UUID actorId);

    /** 判断资产是否为未发布完成制作单的暂存资产。 */
    @Select("SELECT EXISTS (SELECT 1 FROM asset a JOIN work_order wo"
            + " ON wo.workspace_id = a.workspace_id AND wo.staging_asset_id = a.id"
            + " WHERE a.workspace_id = #{workspaceId} AND a.id = #{assetId}"
            + " AND NOT (wo.path IN ('CREATE','SOURCE') AND wo.status = 'PUBLISHED'))")
    boolean staging(@Param("workspaceId") UUID workspaceId, @Param("assetId") UUID assetId);

    /** 按可见性条件分页查询资产并排除暂存资产，使用创建时间与 ID 倒序保证分页稳定。 */
    @Select("SELECT a.* FROM asset a WHERE a.workspace_id = #{workspaceId} AND " + VISIBLE
            + " AND " + HIDE_STAGING
            + " ORDER BY a.created_at DESC, a.id DESC LIMIT #{limit} OFFSET #{offset}")
    List<AssetEntity> visiblePage(
            @Param("workspaceId") UUID workspaceId,
            @Param("actorId") UUID actorId,
            @Param("offset") long offset,
            @Param("limit") int limit);

    /** 按文件对象查询同摘要未撤回未暂存资产，最多返回 10 条。 */
    @Select(
            """
            <script>
            SELECT DISTINCT a.id, a.workspace_id, a.title, a.status, a.current_version_id, a.created_at,
                   a.created_by, a.updated_at, a.updated_by, a.lock_version
            FROM asset a
            JOIN asset_file af ON af.workspace_id = a.workspace_id AND af.asset_id = a.id
            WHERE a.workspace_id = #{workspaceId}
              AND af.file_object_id = #{fileObjectId}
              AND a.status &lt;&gt; 'WITHDRAWN'
              AND
            """
                    + HIDE_STAGING
                    + """
              <if test="ownerId != null">AND a.created_by = CAST(#{ownerId} AS text)</if>
            ORDER BY a.created_at DESC, a.id DESC
            LIMIT 10
            </script>
            """)
    List<AssetEntity> findCandidatesByFile(
            @Param("workspaceId") UUID workspaceId,
            @Param("fileObjectId") UUID fileObjectId,
            @Param("ownerId") UUID ownerId);

    /** 按标题查询同名未撤回未暂存资产，最多返回 10 条。 */
    @Select(
            """
            <script>
            SELECT a.id, a.workspace_id, a.title, a.status, a.current_version_id, a.created_at, a.created_by,
                   a.updated_at, a.updated_by, a.lock_version
            FROM asset a
            WHERE a.workspace_id = #{workspaceId}
              AND a.title = #{title}
              AND a.status &lt;&gt; 'WITHDRAWN'
              AND
            """
                    + HIDE_STAGING
                    + """
              <if test="ownerId != null">AND a.created_by = CAST(#{ownerId} AS text)</if>
            ORDER BY a.created_at DESC, a.id DESC
            LIMIT 10
            </script>
            """)
    List<AssetEntity> findCandidatesByTitle(
            @Param("workspaceId") UUID workspaceId, @Param("title") String title, @Param("ownerId") UUID ownerId);

    /** 按工作空间分页查询资产，使用创建时间和 ID 保证结果顺序稳定。 */
    @Select(
            """
            SELECT a.id, a.workspace_id, a.title, a.status, a.current_version_id, a.created_at, a.created_by, a.updated_at, a.updated_by, a.lock_version
            FROM asset a
            WHERE a.workspace_id = #{workspaceId}
              AND
            """
                    + HIDE_STAGING
                    + """
            ORDER BY a.created_at DESC, a.id DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<AssetEntity> selectPageByWorkspace(
            @Param("workspaceId") UUID workspaceId, @Param("offset") long offset, @Param("limit") int limit);

    /** 仅当资产属于指定工作空间且版本号匹配时更新，并原子递增版本号。 */
    @Update(
            """
            UPDATE asset
            SET title = #{title},
                status = #{status},
                updated_at = #{updatedAt},
                lock_version = lock_version + 1
            WHERE id = #{id}
              AND workspace_id = #{workspaceId}
              AND lock_version = #{lockVersion}
            """)
    int updateWithVersion(
            @Param("id") UUID id,
            @Param("workspaceId") UUID workspaceId,
            @Param("title") String title,
            @Param("status") String status,
            @Param("updatedAt") OffsetDateTime updatedAt,
            @Param("lockVersion") long lockVersion);
}
