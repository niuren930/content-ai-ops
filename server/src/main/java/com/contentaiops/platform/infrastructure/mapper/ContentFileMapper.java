package com.contentaiops.platform.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.ContentFileEntity;
import java.util.UUID;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface ContentFileMapper extends BaseMapper<ContentFileEntity> {
    /** 按工作空间与文件 ID 联合查询，防止跨租户读取。 */
    @Select(
            """
            SELECT id, workspace_id, original_name, size_bytes, mime_type, sha256, object_key,
                   upload_status, security_status, content_processing_status, storage_revision, created_at
            FROM file_object
            WHERE workspace_id = #{workspaceId} AND id = #{fileId}
            """)
    ContentFileEntity selectOneByWorkspaceAndId(@Param("workspaceId") UUID workspaceId, @Param("fileId") UUID fileId);

    /** 按工作空间、摘要与修订号查询已存在的文件对象。 */
    @Select(
            """
            SELECT id, workspace_id, original_name, size_bytes, mime_type, sha256, object_key,
                   upload_status, security_status, content_processing_status, storage_revision, created_at
            FROM file_object
            WHERE workspace_id = #{workspaceId}
              AND sha256 = #{sha256}
              AND storage_revision = #{storageRevision}
            LIMIT 1
            """)
    ContentFileEntity selectOneByWorkspaceAndSha(
            @Param("workspaceId") UUID workspaceId,
            @Param("sha256") String sha256,
            @Param("storageRevision") int storageRevision);

    /** 依赖工作空间、摘要与修订唯一键幂等插入，冲突时由调用方回查已有记录。 */
    @Insert(
            """
            INSERT INTO file_object (
                id, workspace_id, original_name, size_bytes, mime_type, sha256, object_key,
                upload_status, security_status, content_processing_status, storage_revision, created_at
            ) VALUES (
                #{id}, #{workspaceId}, #{originalName}, #{sizeBytes}, #{mimeType}, #{sha256}, #{objectKey},
                #{uploadStatus}, #{securityStatus}, #{contentProcessingStatus}, #{storageRevision}, #{createdAt}
            )
            ON CONFLICT (workspace_id, sha256, storage_revision) DO NOTHING
            """)
    int insertIgnoreConflict(ContentFileEntity entity);
}
