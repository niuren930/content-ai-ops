package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.infrastructure.persistence.entity.UploadAssetRow;
import com.contentaiops.platform.infrastructure.persistence.entity.UploadBatchRow;
import com.contentaiops.platform.infrastructure.persistence.entity.UploadJobRow;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface UploadJobMapper {
    String JOB_COLUMNS = "id, workspace_id, batch_id, status, original_name, size_bytes, declared_mime_type, "
            + "detected_mime_type, mime_type, sha256, file_object_id, duplicate_file_id, failure_code, "
            + "failure_reason, confirm_action, result_asset_id, result_version_id, created_by, created_at, "
            + "updated_at, lock_version, retry_of_job_id ";

    /** 只读已收片总量，合并已启动或非分片任务时不提供续传入口。 */
    @Select(
            "SELECT sum(CASE WHEN p.content IS NULL THEN 0 ELSE p.expected_bytes END) FROM upload_job_part p JOIN upload_job j ON j.workspace_id=p.workspace_id AND j.id=p.job_id WHERE p.workspace_id=#{workspaceId} AND p.job_id=#{jobId} AND NOT j.transfer_claimed AND j.status='UPLOADING'")
    Long receivedPartBytes(@Param("workspaceId") UUID workspaceId, @Param("jobId") UUID jobId);
    /** 查询准备时冻结的声明大小，兼容旧任务空值。 */
    @Select("SELECT declared_size_bytes FROM upload_job WHERE workspace_id=#{workspaceId} AND id=#{jobId}")
    Long declaredSize(@Param("workspaceId") UUID workspaceId, @Param("jobId") UUID jobId);

    /** 同一准备事务内写入不可变的声明值，不修改任务阶段版本。 */
    @Update(
            "UPDATE upload_job SET declared_size_bytes=#{declaredSize} WHERE workspace_id=#{workspaceId} AND id=#{jobId} AND declared_size_bytes IS NULL")
    int recordDeclaredSize(
            @Param("workspaceId") UUID workspaceId,
            @Param("jobId") UUID jobId,
            @Param("declaredSize") long declaredSize);

    /** 状态与唯一接收者抢占在同一事务，避免重复传输彼此覆盖。 */
    @Update(
            "UPDATE upload_job SET transfer_claimed=true,updated_at=clock_timestamp(),lock_version=lock_version+1 WHERE workspace_id=#{workspaceId} AND id=#{jobId} AND status='UPLOADING' AND NOT transfer_claimed AND NOT EXISTS (SELECT 1 FROM upload_job_part p WHERE p.workspace_id=#{workspaceId} AND p.job_id=#{jobId})")
    int claimTransfer(@Param("workspaceId") UUID workspaceId, @Param("jobId") UUID jobId);
    /** 读取上传的追加式阶段记录。 */
    @Select(
            "SELECT id,status,recorded_at FROM upload_job_phase WHERE workspace_id=#{workspaceId} AND job_id=#{jobId} ORDER BY id")
    List<com.contentaiops.platform.domain.upload.UploadPhase> phases(
            @Param("workspaceId") UUID workspaceId, @Param("jobId") UUID jobId);
    /** 锁定批次，防止取消与新任务交叉。 */
    @Select("SELECT id FROM upload_batch WHERE workspace_id=#{workspaceId} AND id=#{batchId} FOR UPDATE")
    UUID lockBatch(@Param("workspaceId") UUID workspaceId, @Param("batchId") UUID batchId);
    /** 批次取消后不再接受追加。 */
    @Update(
            "UPDATE upload_batch SET cancelled_at=coalesce(cancelled_at,clock_timestamp()) WHERE workspace_id=#{workspaceId} AND id=#{batchId}")
    void closeBatch(@Param("workspaceId") UUID workspaceId, @Param("batchId") UUID batchId);
    /** 共享批次封闭后无法再补片，释放尚未进入合并的暂存，不修改其他上传人的任务。 */
    @Delete(
            "DELETE FROM upload_job_part p USING upload_job j WHERE j.workspace_id=#{workspaceId} AND j.batch_id=#{batchId} AND p.workspace_id=j.workspace_id AND p.job_id=j.id AND NOT j.transfer_claimed")
    void discardBatchParts(@Param("workspaceId") UUID workspaceId, @Param("batchId") UUID batchId);
    /** 读取批次关闭状态。 */
    @Select("SELECT cancelled_at IS NOT NULL FROM upload_batch WHERE workspace_id=#{workspaceId} AND id=#{batchId}")
    boolean batchClosed(@Param("workspaceId") UUID workspaceId, @Param("batchId") UUID batchId);
    /** 按阶段更新时间查找超时项，一轮最多一百个。 */
    @Select(
            "SELECT " + JOB_COLUMNS
                    + " FROM upload_job WHERE status IN ('QUEUED','RETRYING','UPLOADING','UPLOADED','CHECKING') AND updated_at < #{before} ORDER BY updated_at LIMIT 100")
    List<UploadJobRow> expired(@Param("before") OffsetDateTime before);
    /** 创建上传批次。 */
    @Insert(
            """
            INSERT INTO upload_batch (id, workspace_id, created_by, created_at)
            VALUES (#{id}, #{workspaceId}, #{createdBy}, #{createdAt})
            """)
    int insertBatch(UploadBatchRow row);

    /** 按工作空间与批次 ID 查询批次。 */
    @Select(
            """
            SELECT id, workspace_id, created_by, created_at
            FROM upload_batch
            WHERE workspace_id = #{workspaceId} AND id = #{batchId}
            """)
    UploadBatchRow findBatch(@Param("workspaceId") UUID workspaceId, @Param("batchId") UUID batchId);

    /** 创建上传任务。 */
    @Insert(
            """
            INSERT INTO upload_job (
                id, workspace_id, batch_id, status, original_name, size_bytes, declared_mime_type,
                detected_mime_type, mime_type, sha256, file_object_id, duplicate_file_id, failure_code,
                failure_reason, confirm_action, result_asset_id, result_version_id, created_by, created_at,
                updated_at, lock_version, retry_of_job_id
            ) VALUES (
                #{id}, #{workspaceId}, #{batchId}, #{status}, #{originalName}, #{sizeBytes}, #{declaredMimeType},
                #{detectedMimeType}, #{mimeType}, #{sha256}, #{fileObjectId}, #{duplicateFileId}, #{failureCode},
                #{failureReason}, #{confirmAction}, #{resultAssetId}, #{resultVersionId}, #{createdBy}, #{createdAt},
                #{updatedAt}, #{lockVersion}, #{retryOfJobId}
            )
            """)
    int insertJob(UploadJobRow row);

    /** 以乐观锁更新任务状态与结果字段。 */
    @Update(
            """
            UPDATE upload_job
            SET status = #{status},
                size_bytes = #{sizeBytes},
                detected_mime_type = #{detectedMimeType},
                mime_type = #{mimeType},
                sha256 = #{sha256},
                file_object_id = #{fileObjectId},
                duplicate_file_id = #{duplicateFileId},
                failure_code = #{failureCode},
                failure_reason = #{failureReason},
                confirm_action = #{confirmAction},
                result_asset_id = #{resultAssetId},
                result_version_id = #{resultVersionId},
                updated_at = #{updatedAt},
                lock_version = lock_version + 1
            WHERE workspace_id = #{workspaceId}
              AND id = #{id}
              AND lock_version = #{lockVersion}
            """)
    int updateJob(UploadJobRow row);

    /** 按工作空间与任务 ID 查询。 */
    @Select(
            """
            SELECT
            """
                    + JOB_COLUMNS
                    + """
            FROM upload_job
            WHERE workspace_id = #{workspaceId} AND id = #{jobId}
            """)
    UploadJobRow findJob(@Param("workspaceId") UUID workspaceId, @Param("jobId") UUID jobId);

    /** 按工作空间与任务 ID 查询并锁定任务行。 */
    @Select(
            """
            SELECT
            """
                    + JOB_COLUMNS
                    + """
            FROM upload_job
            WHERE workspace_id = #{workspaceId} AND id = #{jobId}
            FOR UPDATE
            """)
    UploadJobRow lockJob(@Param("workspaceId") UUID workspaceId, @Param("jobId") UUID jobId);

    /** 批量锁定非空任务集合。按 UUID 升序获取行锁，与批次取消的顺序一致。 */
    @Select(
            "<script>SELECT " + JOB_COLUMNS
                    + """
            FROM upload_job
            WHERE workspace_id = #{workspaceId} AND id IN
              <foreach collection="jobIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            ORDER BY id FOR UPDATE
            </script>
            """)
    List<UploadJobRow> lockJobs(@Param("workspaceId") UUID workspaceId, @Param("jobIds") List<UUID> jobIds);

    /** 按工作空间、上传人、状态、批次、扩展名、失败原因与创建时间范围分页查询上传任务。 */
    @Select(
            """
            <script>
            SELECT
            """
                    + JOB_COLUMNS
                    + """
            FROM upload_job
            WHERE workspace_id = #{workspaceId}
              <if test="createdBy != null">AND created_by = #{createdBy}</if>
              <if test="status != null">AND status = #{status}</if>
              <if test="batchId != null">AND batch_id = #{batchId}</if>
              <if test="extension != null">AND lower(original_name) LIKE CONCAT('%.', #{extension})</if>
              <if test="failureCode != null">AND failure_code = #{failureCode}</if>
              <if test="createdFrom != null">AND created_at &gt;= #{createdFrom}</if>
              <if test="createdTo != null">AND created_at &lt;= #{createdTo}</if>
            ORDER BY created_at DESC, id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<UploadJobRow> listJobs(
            @Param("workspaceId") UUID workspaceId,
            @Param("createdBy") UUID createdBy,
            @Param("status") String status,
            @Param("batchId") UUID batchId,
            @Param("extension") String extension,
            @Param("failureCode") String failureCode,
            @Param("createdFrom") OffsetDateTime createdFrom,
            @Param("createdTo") OffsetDateTime createdTo,
            @Param("offset") long offset,
            @Param("limit") int limit);

    /** 判断原上传任务是否已有待确认或已登记的重试任务。 */
    @Select(
            """
            SELECT EXISTS (
                SELECT 1 FROM upload_job
                WHERE workspace_id = #{workspaceId}
                  AND retry_of_job_id = #{originalJobId}
                  AND status IN ('QUEUED','RETRYING','UPLOADING','UPLOADED','CHECKING','READY_FOR_CONFIRM','IMPORTED')
            )
            """)
    boolean hasActiveRetry(@Param("workspaceId") UUID workspaceId, @Param("originalJobId") UUID originalJobId);

    /** 查询指定批次内的上传任务，按创建时间升序排列。 */
    @Select(
            """
            <script>
            SELECT
            """
                    + JOB_COLUMNS
                    + """
            FROM upload_job
            WHERE workspace_id = #{workspaceId}
              AND batch_id = #{batchId}
              <if test="createdBy != null">AND created_by = #{createdBy}</if>
            ORDER BY created_at ASC, id ASC
            </script>
            """)
    List<UploadJobRow> listJobsByBatch(
            @Param("workspaceId") UUID workspaceId, @Param("batchId") UUID batchId, @Param("createdBy") UUID createdBy);

    /** 按创建时间倒序分页查询上传批次。 */
    @Select(
            """
            <script>
            SELECT id, workspace_id, created_by, created_at
            FROM upload_batch
            WHERE workspace_id = #{workspaceId}
              <if test="createdBy != null">AND created_by = #{createdBy}</if>
            ORDER BY created_at DESC, id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<UploadBatchRow> listBatches(
            @Param("workspaceId") UUID workspaceId,
            @Param("createdBy") UUID createdBy,
            @Param("offset") long offset,
            @Param("limit") int limit);

    /** 查询重复候选文件已关联的未撤回资产摘要。 */
    @Select(
            """
            SELECT a.id AS asset_id, a.title AS title, a.status AS status
            FROM asset_file af
            JOIN asset a ON a.workspace_id = af.workspace_id AND a.id = af.asset_id
            WHERE af.workspace_id = #{workspaceId}
              AND af.file_object_id = #{fileObjectId}
              AND a.status <> 'WITHDRAWN'
              AND (CAST(#{actorId} AS uuid) IS NULL OR """
                    + AssetMapper.VISIBLE + """
)
              AND """ + " " + AssetMapper.HIDE_STAGING
                    + """
            ORDER BY a.created_at DESC, a.id DESC
            LIMIT 20
            """)
    List<UploadAssetRow> findLinkedAssets(
            @Param("workspaceId") UUID workspaceId,
            @Param("fileObjectId") UUID fileObjectId,
            @Param("actorId") UUID actorId);
}
