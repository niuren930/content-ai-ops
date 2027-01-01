package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.application.port.out.upload.UploadParts;
import com.contentaiops.platform.domain.upload.UploadManifest;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.*;

/** 通过空间和上传任务复合键隔离分片，终态清理由同事务数据库触发器负责。 */
@Mapper
public interface UploadPartsMapper extends UploadParts {
    /** 按编号还原清单，不把大字段带到进度查询。 */
    @Override
    @Select(
            "SELECT part_no AS number,expected_sha256 AS sha256,content IS NOT NULL AS received FROM upload_job_part WHERE workspace_id=#{ws} AND job_id=#{job} ORDER BY part_no")
    List<Part> list(@Param("ws") UUID ws, @Param("job") UUID job);
    /** 单片重放也须核对第一次登记的摘要。 */
    @Override
    @Select(
            "SELECT part_no AS number,expected_sha256 AS sha256,content IS NOT NULL AS received FROM upload_job_part WHERE workspace_id=#{ws} AND job_id=#{job} AND part_no=#{number}")
    Part find(@Param("ws") UUID ws, @Param("job") UUID job, @Param("number") int number);
    /** 在上传任务锁内核对是否已有接收者。 */
    @Override
    @Select("SELECT transfer_claimed FROM upload_job WHERE workspace_id=#{ws} AND id=#{job}")
    boolean claimed(@Param("ws") UUID ws, @Param("job") UUID job);
    /** 空间内所有尚未终结的分片按期望字节合计。 */
    @Override
    @Select("SELECT coalesce(sum(expected_bytes),0) FROM upload_job_part WHERE workspace_id=#{ws}")
    long reserved(@Param("ws") UUID ws);
    /** 仅一次性创建完整清单，按序号计算各片长度。 */
    @Insert(
            """
        <script>INSERT INTO upload_job_part(workspace_id,job_id,part_no,expected_bytes,expected_sha256) VALUES
        <foreach collection="manifest.hashes" item="hash" index="idx" separator=",">
          (#{ws},#{job},#{idx},LEAST(#{partSize}, #{manifest.sizeBytes} - CAST(#{idx} AS bigint)*#{partSize}),#{hash})
        </foreach></script>
        """)
    void insert(
            @Param("ws") UUID ws,
            @Param("job") UUID job,
            @Param("manifest") UploadManifest manifest,
            @Param("partSize") int partSize);
    /** 按领域协议给定的固定分片大小计算尾片。 */
    @Override
    default void create(UUID ws, UUID job, UploadManifest manifest) {
        insert(ws, job, manifest, UploadManifest.PART_BYTES);
    }
    /** 已接收内容不允许覆盖，幂等重放由应用层验证。 */
    @Override
    @Update(
            "UPDATE upload_job_part SET content=#{bytes} WHERE workspace_id=#{ws} AND job_id=#{job} AND part_no=#{number} AND content IS NULL")
    int put(@Param("ws") UUID ws, @Param("job") UUID job, @Param("number") int number, @Param("bytes") byte[] bytes);
    /** 单片合并时分次取出字节，避免一次加载所有大字段。 */
    @Override
    @Select("SELECT content FROM upload_job_part WHERE workspace_id=#{ws} AND job_id=#{job} AND part_no=#{number}")
    Block read(@Param("ws") UUID ws, @Param("job") UUID job, @Param("number") int number);
    /** 进度变化只延长任务存活时间，不添加重复的阶段记录。 */
    @Override
    @Update(
            "UPDATE upload_job SET updated_at=clock_timestamp(),lock_version=lock_version+1 WHERE workspace_id=#{ws} AND id=#{job} AND status='UPLOADING' AND NOT transfer_claimed")
    void touch(@Param("ws") UUID ws, @Param("job") UUID job);
    /** 全部分片已核对后独占原有传输提交入口。 */
    @Override
    @Update(
            "UPDATE upload_job SET transfer_claimed=true,updated_at=clock_timestamp(),lock_version=lock_version+1 WHERE workspace_id=#{ws} AND id=#{job} AND status='UPLOADING' AND NOT transfer_claimed")
    boolean claim(@Param("ws") UUID ws, @Param("job") UUID job);
}
