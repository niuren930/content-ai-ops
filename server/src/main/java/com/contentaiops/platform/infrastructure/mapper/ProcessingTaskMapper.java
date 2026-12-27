package com.contentaiops.platform.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.ProcessingTaskEntity;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ProcessingTaskMapper extends BaseMapper<ProcessingTaskEntity> {
    /** 幂等插入任务，重复事件不会创建第二条同类型任务。 */
    @Insert(
            """
            INSERT INTO file_processing_task (
                id, workspace_id, file_object_id, task_type, status, attempts, max_attempts,
                available_at, created_at, updated_at, request_id, trace_id
            ) VALUES (
                #{id}, #{workspaceId}, #{fileObjectId}, #{taskType}, #{status}, #{attempts}, #{maxAttempts},
                #{availableAt}, #{createdAt}, #{updatedAt}, #{requestId}, #{traceId}
            )
            ON CONFLICT (workspace_id, file_object_id, task_type) DO NOTHING
            """)
    int insertIgnoreConflict(ProcessingTaskEntity entity);

    /** 新上传事件到达时重置终态失败任务，使其重新进入待扫描队列。 */
    @Update(
            """
            UPDATE file_processing_task
            SET status = 'PENDING',
                attempts = 0,
                max_attempts = #{maxAttempts},
                available_at = #{now},
                started_at = NULL,
                finished_at = NULL,
                last_error = NULL,
                updated_at = #{now},
                request_id = #{requestId},
                trace_id = #{traceId}
            WHERE workspace_id = #{workspaceId}
              AND file_object_id = #{fileObjectId}
              AND task_type = #{taskType}
              AND status = 'FAILED'
            """)
    int resetFailedForRetry(
            @Param("workspaceId") UUID workspaceId,
            @Param("fileObjectId") UUID fileObjectId,
            @Param("taskType") String taskType,
            @Param("maxAttempts") int maxAttempts,
            @Param("now") OffsetDateTime now,
            @Param("requestId") String requestId,
            @Param("traceId") String traceId);

    /** 按工作空间、文件与任务类型查询幂等任务。 */
    @Select(
            """
            SELECT id, workspace_id, file_object_id, task_type, status, attempts, max_attempts,
                   available_at, started_at, finished_at, last_error, created_at, updated_at, request_id, trace_id
            FROM file_processing_task
            WHERE workspace_id = #{workspaceId}
              AND file_object_id = #{fileObjectId}
              AND task_type = #{taskType}
            """)
    ProcessingTaskEntity selectOne(
            @Param("workspaceId") UUID workspaceId,
            @Param("fileObjectId") UUID fileObjectId,
            @Param("taskType") String taskType);

    /** 回收租约过期且已达重试上限的任务，防止 Worker 崩溃后无限重复执行。 */
    @Select(
            """
            UPDATE file_processing_task task
            SET status = 'FAILED',
                finished_at = #{now},
                updated_at = #{now},
                last_error = '任务租约过期且已达最大尝试次数'
            WHERE task.status = 'PROCESSING'
              AND task.started_at IS NOT NULL
              AND task.started_at < #{leaseBefore}
              AND task.attempts >= task.max_attempts
            RETURNING task.id,
                      task.workspace_id,
                      task.file_object_id,
                      task.task_type,
                      task.status,
                      task.attempts,
                      task.max_attempts,
                      task.available_at,
                      task.started_at,
                      task.finished_at,
                      task.last_error,
                      task.created_at,
                      task.updated_at, task.request_id, task.trace_id
            """)
    List<ProcessingTaskEntity> failExpiredExhausted(
            @Param("now") OffsetDateTime now, @Param("leaseBefore") OffsetDateTime leaseBefore);

    /** 使用 SKIP LOCKED 领取待处理或租约已过期的任务。 */
    @Select(
            """
            WITH picked AS (
                SELECT id
                FROM file_processing_task
                WHERE (
                    status = 'PENDING'
                    AND available_at <= #{now}
                    AND attempts < max_attempts
                ) OR (
                    status = 'PROCESSING'
                    AND started_at IS NOT NULL
                    AND started_at < #{leaseBefore}
                    AND attempts < max_attempts
                )
                ORDER BY created_at ASC, id ASC
                LIMIT 1
                FOR UPDATE SKIP LOCKED
            )
            UPDATE file_processing_task task
            SET status = 'PROCESSING',
                attempts = task.attempts + 1,
                started_at = #{now},
                finished_at = NULL,
                updated_at = #{now}
            FROM picked
            WHERE task.id = picked.id
            RETURNING task.id,
                      task.workspace_id,
                      task.file_object_id,
                      task.task_type,
                      task.status,
                      task.attempts,
                      task.max_attempts,
                      task.available_at,
                      task.started_at,
                      task.finished_at,
                      task.last_error,
                      task.created_at,
                      task.updated_at, task.request_id, task.trace_id
            """)
    ProcessingTaskEntity claimNext(@Param("now") OffsetDateTime now, @Param("leaseBefore") OffsetDateTime leaseBefore);

    /** 标记任务完成。 */
    @Select(
            affectData = true,
            value =
                    """
            UPDATE file_processing_task
            SET status = 'COMPLETED',
                finished_at = #{now},
                updated_at = #{now},
                last_error = NULL
            WHERE id = #{taskId}
              AND status = 'PROCESSING'
            RETURNING id,attempts,request_id,trace_id
            """)
    ProcessingTaskEntity markCompleted(@Param("taskId") UUID taskId, @Param("now") OffsetDateTime now);

    /** 标记任务等待下一次重试。 */
    @Select(
            affectData = true,
            value =
                    """
            UPDATE file_processing_task
            SET status = 'PENDING',
                available_at = #{availableAt},
                started_at = NULL,
                finished_at = NULL,
                updated_at = #{availableAt},
                last_error = #{lastError}
            WHERE id = #{taskId}
              AND status = 'PROCESSING'
            RETURNING id,attempts,request_id,trace_id
            """)
    ProcessingTaskEntity markRetry(
            @Param("taskId") UUID taskId,
            @Param("availableAt") OffsetDateTime availableAt,
            @Param("lastError") String lastError);

    /** 标记任务永久失败。 */
    @Select(
            affectData = true,
            value =
                    """
            UPDATE file_processing_task
            SET status = 'FAILED',
                finished_at = #{now},
                updated_at = #{now},
                last_error = #{lastError}
            WHERE id = #{taskId}
              AND status = 'PROCESSING'
            RETURNING id,attempts,request_id,trace_id
            """)
    ProcessingTaskEntity markFailed(
            @Param("taskId") UUID taskId, @Param("now") OffsetDateTime now, @Param("lastError") String lastError);
}
