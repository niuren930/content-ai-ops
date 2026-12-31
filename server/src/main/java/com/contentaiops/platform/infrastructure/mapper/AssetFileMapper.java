package com.contentaiops.platform.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.AssetFileEntity;
import com.contentaiops.platform.infrastructure.persistence.entity.AssetFileRow;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface AssetFileMapper extends BaseMapper<AssetFileEntity> {
    String ACTIVE_VERSION = "v.status <> 'WITHDRAWN' AND v.license_status NOT IN ('REVOKED', 'DENIED') AND "
            + "(v.status <> 'PUBLISHED' OR (v.license_status = 'VERIFIED' AND "
            + "CAST(v.content #>> '{sourceLicense,validFrom}' AS timestamptz) <= now() AND "
            + "now() < CAST(v.content #>> '{sourceLicense,validUntil}' AS timestamptz)))";
    String FILE_VISIBLE =
            "(af.created_by = CAST(#{actorId} AS text) OR EXISTS (SELECT 1 FROM asset_version_file svf JOIN asset_version sv ON sv.workspace_id = svf.workspace_id AND sv.id = svf.version_id WHERE svf.workspace_id = af.workspace_id AND svf.file_id = af.file_object_id AND sv.asset_id = af.asset_id AND (sv.created_by = #{actorId} OR sv.reviewer_id = #{actorId})))";

    /** 同批返回每份资产的首选附件；精确预览也按同一资产关联核验许可，不借用其他资产的授权。 */
    @Select(
            """
        <script>
            SELECT DISTINCT ON (af.asset_id) af.id AS attachment_id,
                   af.created_by AS attachment_created_by,
                   af.created_at AS attachment_created_at,
                   af.asset_id AS asset_id,
                   fo.id AS file_id,
                   fo.workspace_id AS workspace_id,
                   fo.original_name AS original_name,
                   fo.size_bytes AS size_bytes,
                   fo.mime_type AS mime_type,
                   fo.sha256 AS sha256,
                   fo.object_key AS object_key,
                   fo.lifecycle_status AS lifecycle_status,
                   fo.updated_at AS file_updated_at,
                   fo.lock_version AS file_lock_version,
                   fo.upload_status AS upload_status,
                   fo.security_status AS security_status,
                   fo.content_processing_status AS content_processing_status,
                   fo.storage_revision AS storage_revision,
                   fo.created_at AS file_created_at
        FROM asset_file af
        JOIN asset a ON a.workspace_id=af.workspace_id AND a.id=af.asset_id
        JOIN file_object fo ON fo.workspace_id=af.workspace_id AND fo.id=af.file_object_id
        WHERE af.workspace_id=#{workspaceId} AND a.status != 'WITHDRAWN'
          AND fo.lifecycle_status='ACTIVE' AND fo.security_status='CLEAN'
          AND af.asset_id IN <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
          <if test="fileId != null">AND fo.id=#{fileId}</if>
          AND
        """
                    + AssetMapper.HIDE_STAGING + """
          <if test="restrictedAssets"> AND
        """
                    + AssetMapper.VISIBLE
                    + """
          </if>
          AND (
            (NOT EXISTS (SELECT 1 FROM asset_version_file vf JOIN asset_version v ON v.workspace_id=vf.workspace_id AND v.id=vf.version_id
               WHERE vf.workspace_id=af.workspace_id AND vf.file_id=af.file_object_id AND v.asset_id=af.asset_id)
              AND NOT EXISTS (SELECT 1 FROM work_order wo WHERE wo.workspace_id=af.workspace_id AND wo.staging_asset_id=af.asset_id)
              <if test="restrictedFiles">AND af.created_by=CAST(#{actorId} AS text)</if>)
            OR EXISTS (SELECT 1 FROM asset_version_file vf JOIN asset_version v ON v.workspace_id=vf.workspace_id AND v.id=vf.version_id
               WHERE vf.workspace_id=af.workspace_id AND vf.file_id=af.file_object_id AND v.asset_id=af.asset_id
                 <if test="restrictedFiles">AND (v.created_by=#{actorId} OR v.reviewer_id=#{actorId})</if>
                 AND <![CDATA[
        """
                    + ACTIVE_VERSION
                    + """
                 ]]>
            )
          )
        ORDER BY af.asset_id,
          EXISTS (SELECT 1 FROM asset_version_file current_file WHERE current_file.workspace_id=a.workspace_id
            AND current_file.version_id=a.current_version_id AND current_file.file_id=af.file_object_id) DESC,
          (fo.mime_type IN ('image/jpeg','image/png')) DESC, af.created_at DESC,af.id DESC
        </script>
        """)
    List<AssetFileRow> previews(
            @Param("workspaceId") UUID workspaceId,
            @Param("ids") List<UUID> ids,
            @Param("fileId") UUID fileId,
            @Param("actorId") UUID actorId,
            @Param("restrictedAssets") boolean restrictedAssets,
            @Param("restrictedFiles") boolean restrictedFiles);

    /** 判断操作人是否可通过未撤回资产或其有效版本访问指定文件对象。 */
    @Select(
            "SELECT EXISTS (SELECT 1 FROM asset_file af JOIN asset a ON a.workspace_id = af.workspace_id AND a.id = af.asset_id "
                    + "WHERE af.workspace_id = #{workspaceId} AND af.file_object_id = #{fileId} AND a.status <> 'WITHDRAWN' AND ("
                    + "(af.created_by = CAST(#{actorId} AS text) AND NOT EXISTS (SELECT 1 FROM asset_version_file vf JOIN asset_version v ON v.workspace_id = vf.workspace_id AND v.id = vf.version_id WHERE vf.workspace_id = af.workspace_id AND vf.file_id = af.file_object_id AND v.asset_id = af.asset_id)"
                    + " AND NOT EXISTS (SELECT 1 FROM work_order wo WHERE wo.workspace_id = af.workspace_id AND wo.staging_asset_id = af.asset_id))"
                    + " OR EXISTS (SELECT 1 FROM asset_version_file vf JOIN asset_version v ON v.workspace_id = vf.workspace_id AND v.id = vf.version_id WHERE vf.workspace_id = af.workspace_id AND vf.file_id = af.file_object_id AND v.asset_id = af.asset_id AND "
                    + ACTIVE_VERSION + " AND (v.created_by = #{actorId} OR v.reviewer_id = #{actorId}))) )")
    boolean hasAccessibleAsset(
            @Param("workspaceId") UUID workspaceId, @Param("fileId") UUID fileId, @Param("actorId") UUID actorId);

    /** 判断资产是否为未发布完成制作单的暂存资产。 */
    @Select("SELECT EXISTS (SELECT 1 FROM work_order wo WHERE wo.workspace_id = #{workspaceId}"
            + " AND wo.staging_asset_id = #{assetId}"
            + " AND NOT (wo.path IN ('CREATE','SOURCE') AND wo.status = 'PUBLISHED'))")
    boolean isWorkOrderStagingAsset(@Param("workspaceId") UUID workspaceId, @Param("assetId") UUID assetId);

    /** 按工作空间与资产分页查询操作人可见的关联文件，结果按关联创建时间与 ID 倒序排列。 */
    @Select(
            "SELECT af.id AS attachment_id, af.created_by AS attachment_created_by, af.created_at AS attachment_created_at, "
                    + "af.asset_id, fo.id AS file_id, fo.workspace_id, fo.original_name, fo.size_bytes, fo.mime_type, fo.sha256, fo.object_key, "
                    + "fo.lifecycle_status, fo.updated_at AS file_updated_at, fo.lock_version AS file_lock_version, fo.upload_status, fo.security_status, fo.content_processing_status, fo.storage_revision, fo.created_at AS file_created_at "
                    + "FROM asset_file af JOIN file_object fo ON fo.workspace_id = af.workspace_id AND fo.id = af.file_object_id "
                    + "WHERE af.workspace_id = #{workspaceId} AND af.asset_id = #{assetId} AND " + FILE_VISIBLE
                    + " ORDER BY af.created_at DESC, af.id DESC LIMIT #{limit} OFFSET #{offset}")
    List<AssetFileRow> visibleByAsset(
            @Param("workspaceId") UUID workspaceId,
            @Param("assetId") UUID assetId,
            @Param("actorId") UUID actorId,
            @Param("offset") long offset,
            @Param("limit") int limit);

    /** 判断文件对象是否关联到未撤回资产或具有有效版本的资产。 */
    @Select(
            """
            SELECT EXISTS (
                SELECT 1 FROM asset_file af JOIN asset a
                  ON a.workspace_id = af.workspace_id AND a.id = af.asset_id
                WHERE af.workspace_id = #{workspaceId} AND af.file_object_id = #{fileId}
                  AND a.status <> 'WITHDRAWN'
                  AND (
                    (NOT EXISTS (SELECT 1 FROM asset_version_file vf JOIN asset_version v
                      ON v.workspace_id = vf.workspace_id AND v.id = vf.version_id
                      WHERE vf.workspace_id = af.workspace_id AND vf.file_id = af.file_object_id AND v.asset_id = af.asset_id)
                     AND NOT EXISTS (SELECT 1 FROM work_order wo
                       WHERE wo.workspace_id = af.workspace_id AND wo.staging_asset_id = af.asset_id))
                    OR EXISTS (SELECT 1 FROM asset_version_file vf JOIN asset_version v
                      ON v.workspace_id = vf.workspace_id AND v.id = vf.version_id
                      WHERE vf.workspace_id = af.workspace_id AND vf.file_id = af.file_object_id AND v.asset_id = af.asset_id
                        AND
            """
                    + ACTIVE_VERSION + """
                    )
                  )
            )
            """)
    boolean hasActiveAsset(@Param("workspaceId") UUID workspaceId, @Param("fileId") UUID fileId);

    /** 依赖工作空间、资产与文件唯一键幂等建立关联。 */
    @Insert(
            """
            INSERT INTO asset_file (id, workspace_id, asset_id, file_object_id, created_by, created_at)
            VALUES (#{id}, #{workspaceId}, #{assetId}, #{fileObjectId}, #{createdBy}, #{createdAt})
            ON CONFLICT (workspace_id, asset_id, file_object_id) DO NOTHING
            """)
    int insertIgnoreConflict(AssetFileEntity entity);

    /** 按工作空间、资产与文件联合查询完整关联视图。 */
    @Select(
            """
            SELECT af.id AS attachment_id,
                   af.created_by AS attachment_created_by,
                   af.created_at AS attachment_created_at,
                   af.asset_id AS asset_id,
                   fo.id AS file_id,
                   fo.workspace_id AS workspace_id,
                   fo.original_name AS original_name,
                   fo.size_bytes AS size_bytes,
                   fo.mime_type AS mime_type,
                   fo.sha256 AS sha256,
                   fo.object_key AS object_key,
                   fo.lifecycle_status AS lifecycle_status,
                   fo.updated_at AS file_updated_at,
                   fo.lock_version AS file_lock_version,
                   fo.upload_status AS upload_status,
                   fo.security_status AS security_status,
                   fo.content_processing_status AS content_processing_status,
                   fo.storage_revision AS storage_revision,
                   fo.created_at AS file_created_at
            FROM asset_file af
            JOIN file_object fo
              ON fo.id = af.file_object_id
             AND fo.workspace_id = af.workspace_id
            WHERE af.workspace_id = #{workspaceId}
              AND af.asset_id = #{assetId}
              AND af.file_object_id = #{fileId}
            """)
    AssetFileRow selectOne(
            @Param("workspaceId") UUID workspaceId, @Param("assetId") UUID assetId, @Param("fileId") UUID fileId);

    /** 按工作空间与资产分页查询关联文件，使用关联时间和 ID 保持顺序稳定。 */
    @Select(
            """
            SELECT af.id AS attachment_id,
                   af.created_by AS attachment_created_by,
                   af.created_at AS attachment_created_at,
                   af.asset_id AS asset_id,
                   fo.id AS file_id,
                   fo.workspace_id AS workspace_id,
                   fo.original_name AS original_name,
                   fo.size_bytes AS size_bytes,
                   fo.mime_type AS mime_type,
                   fo.sha256 AS sha256,
                   fo.object_key AS object_key,
                   fo.lifecycle_status AS lifecycle_status,
                   fo.updated_at AS file_updated_at,
                   fo.lock_version AS file_lock_version,
                   fo.upload_status AS upload_status,
                   fo.security_status AS security_status,
                   fo.content_processing_status AS content_processing_status,
                   fo.storage_revision AS storage_revision,
                   fo.created_at AS file_created_at
            FROM asset_file af
            JOIN file_object fo
              ON fo.id = af.file_object_id
             AND fo.workspace_id = af.workspace_id
            WHERE af.workspace_id = #{workspaceId}
              AND af.asset_id = #{assetId}
            ORDER BY af.created_at DESC, af.id DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<AssetFileRow> selectPageByAsset(
            @Param("workspaceId") UUID workspaceId,
            @Param("assetId") UUID assetId,
            @Param("offset") long offset,
            @Param("limit") int limit);
}
