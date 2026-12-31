package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.application.port.out.operations.OperationsRepository;
import com.contentaiops.platform.domain.operations.WorkspaceMetrics.*;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.*;

/** MyBatis 只读端口适配器，直接映射不包含凭证或文件内容的统计投影。 */
@Mapper
public interface OperationsMapper extends OperationsRepository {
    /** 授权后的单空间任务集；不加载文件名、对象键、原始错误或事件正文。 */
    String TASKS =
            """
            SELECT 'OUTBOX' AS kind,id,status,attempts,created_at,available_at,locked_at AS started_at,request_id,trace_id
            FROM outbox_event WHERE workspace_id=#{workspaceId}
            UNION ALL
            SELECT 'SCAN' AS kind,id,status,attempts,created_at,available_at,started_at,request_id,trace_id
            FROM file_processing_task WHERE workspace_id=#{workspaceId}
            """;

    /** 上传重试按替换任务计数，成功和拒绝审计限定左闭右开时间窗。 */
    @Override
    @Select(
            """
        SELECT u.*,a.*, (SELECT max(scanned_at) FROM file_object WHERE workspace_id=#{workspaceId}) AS last_scan_at FROM (
          SELECT count(*) FILTER (WHERE status IN ('QUEUED','RETRYING','UPLOADING','UPLOADED','CHECKING')) AS uploading,
            count(*) FILTER (WHERE status='FAILED') AS upload_failed,
            count(*) FILTER (WHERE status='QUARANTINED') AS quarantined,
            count(*) FILTER (WHERE retry_of_job_id IS NOT NULL) AS upload_retries
          FROM upload_job WHERE workspace_id=#{workspaceId}
        ) u CROSS JOIN (
          SELECT count(*) FILTER (WHERE outcome='SUCCESS') AS audit_success,
            count(*) FILTER (WHERE outcome='DENIED') AS audit_denied
          FROM audit_event WHERE workspace_id=#{workspaceId} AND created_at>=#{since} AND created_at<#{now}
        ) a
        """)
    Activity activity(
            @Param("workspaceId") UUID workspaceId,
            @Param("since") OffsetDateTime since,
            @Param("now") OffsetDateTime now);

    /** 保留空队列；首次领取不是重试，处于退避的任务不计入就绪积压时间。 */
    @Override
    @Select(
            "WITH tasks AS (" + TASKS
                    + """
        )
        SELECT q.kind, count(*) FILTER (WHERE status='PENDING') AS pending,
          count(*) FILTER (WHERE status='PROCESSING') AS processing,
          count(*) FILTER (WHERE status='FAILED') AS failed,
          count(*) FILTER (WHERE status IN ('PUBLISHED','COMPLETED')) AS completed,
          count(*) FILTER (WHERE status='PENDING' AND attempts>0) AS retrying,
          sum(greatest(attempts-1,0))::bigint AS retries,
          count(*) FILTER (WHERE status='PROCESSING' AND started_at<#{leaseBefore}) AS expired,
          greatest(0,floor(extract(epoch FROM (CAST(#{now} AS timestamptz) -
            min(available_at) FILTER (WHERE status='PENDING')))))::bigint AS oldest_ready_seconds
        FROM (VALUES ('OUTBOX'),('SCAN')) q(kind) LEFT JOIN tasks t ON t.kind=q.kind
        GROUP BY q.kind ORDER BY q.kind
        """)
    List<Queue> queues(
            @Param("workspaceId") UUID workspaceId,
            @Param("now") OffsetDateTime now,
            @Param("leaseBefore") OffsetDateTime leaseBefore);

    /** 默认按创建时间倒序，按标识查询时不改变全空间计数。 */
    @Override
    @Select(
            "<script>SELECT kind,id,status,attempts,created_at,CASE WHEN status='PENDING' THEN available_at END AS available_at,request_id,trace_id FROM ("
                    + TASKS
                    + """
        ) t
        <if test="correlation != null">WHERE request_id=#{correlation} OR trace_id=#{correlation}</if>
        ORDER BY created_at DESC,kind,id LIMIT #{limit}
        </script>
        """)
    List<Task> tasks(
            @Param("workspaceId") UUID workspaceId,
            @Param("correlation") String correlation,
            @Param("limit") int limit);
}
