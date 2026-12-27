package com.contentaiops.platform.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.ContentFileEntity;
import java.util.UUID;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ContentFileMapper extends BaseMapper<ContentFileEntity> {
    /** 在固定空间锁顺序之后锁定文件，防止并发归档后仍创建引用。 */
    @Select("SELECT id FROM file_object WHERE workspace_id=#{workspaceId} AND id=#{fileId} FOR UPDATE")
    UUID lockForUse(@Param("workspaceId") UUID workspaceId, @Param("fileId") UUID fileId);
    /** 将状态为 UPLOADED 的文件对象标记为已导入并原子递增乐观锁版本号，条件不满足时返回 0。 */
    @Update(
            "UPDATE file_object SET upload_status = 'IMPORTED', updated_at = now(), lock_version = lock_version + 1 WHERE workspace_id = #{workspaceId} AND id = #{fileId} AND upload_status = 'UPLOADED' AND lifecycle_status = 'ACTIVE'")
    int markImported(@Param("workspaceId") UUID workspaceId, @Param("fileId") UUID fileId);

    /** 汇总工作空间内已存文件对象的字节总数。 */
    @Select(
            "SELECT COALESCE(SUM(size_bytes), 0) FROM file_object WHERE workspace_id = #{workspaceId} AND lifecycle_status <> 'DELETED'")
    long sumStoredBytes(@Param("workspaceId") UUID workspaceId);

    /** 按工作空间与文件 ID 联合查询，防止跨租户读取。 */
    @Select(
            """
            SELECT id, workspace_id, original_name, size_bytes, mime_type, sha256, object_key,
                   upload_status, security_status, content_processing_status, storage_revision,
                   created_at, updated_at, lock_version, lifecycle_status
            FROM file_object
            WHERE workspace_id = #{workspaceId} AND id = #{fileId}
            """)
    ContentFileEntity selectOneByWorkspaceAndId(@Param("workspaceId") UUID workspaceId, @Param("fileId") UUID fileId);

    /** 按工作空间、摘要与修订号查询已存在的文件对象。 */
    @Select(
            """
            SELECT id, workspace_id, original_name, size_bytes, mime_type, sha256, object_key,
                   upload_status, security_status, content_processing_status, storage_revision,
                   created_at, updated_at, lock_version, lifecycle_status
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

    /** 按摘要读取最新修订，已清理对象保留墓碑供新上传分配下一修订。 */
    @Select(
            "SELECT * FROM file_object WHERE workspace_id=#{workspaceId} AND sha256=#{sha256} ORDER BY storage_revision DESC LIMIT 1")
    ContentFileEntity selectLatestByWorkspaceAndSha(
            @Param("workspaceId") UUID workspaceId, @Param("sha256") String sha256);

    /** 依赖工作空间、摘要与修订唯一键幂等插入，冲突时由调用方回查已有记录。 */
    @Insert(
            """
            INSERT INTO file_object (
                id, workspace_id, original_name, size_bytes, mime_type, sha256, object_key,
                upload_status, security_status, content_processing_status, storage_revision,
                created_at, updated_at, lock_version, lifecycle_status
            ) VALUES (
                #{id}, #{workspaceId}, #{originalName}, #{sizeBytes}, #{mimeType}, #{sha256}, #{objectKey},
                #{uploadStatus}, #{securityStatus}, #{contentProcessingStatus}, #{storageRevision},
                #{createdAt}, #{updatedAt}, #{lockVersion}, #{lifecycleStatus}
            )
            ON CONFLICT (workspace_id, sha256, storage_revision) DO NOTHING
            """)
    int insertIgnoreConflict(ContentFileEntity entity);

    /** 使用工作空间、文件 ID 与乐观锁版本号更新安全状态。 */
    @Update(
            """
            UPDATE file_object
            SET security_status = #{securityStatus},
                updated_at = #{updatedAt},
                lock_version = lock_version + 1
            WHERE workspace_id = #{workspaceId}
              AND id = #{id}
              AND lock_version = #{lockVersion}
            """)
    int updateSecurityStatus(
            @Param("workspaceId") UUID workspaceId,
            @Param("id") UUID id,
            @Param("securityStatus") String securityStatus,
            @Param("updatedAt") java.time.OffsetDateTime updatedAt,
            @Param("lockVersion") long lockVersion);
}
