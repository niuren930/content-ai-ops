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
