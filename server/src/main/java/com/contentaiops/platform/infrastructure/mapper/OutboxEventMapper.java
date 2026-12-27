package com.contentaiops.platform.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.contentaiops.platform.domain.processing.OutboxEvent;
import com.contentaiops.platform.infrastructure.persistence.entity.OutboxEventEntity;
import java.time.OffsetDateTime;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface OutboxEventMapper extends BaseMapper<OutboxEventEntity> {
    /** 写入 JSONB 载荷的 Outbox 事件。 */
    @Insert(
            """
            INSERT INTO outbox_event (
                id, workspace_id, aggregate_type, aggregate_id, event_type, payload,
                status, attempts, available_at, created_at, request_id, trace_id
            ) VALUES (
                #{id}, #{workspaceId}, #{aggregateType}, #{aggregateId}, #{eventType}, #{payload}::jsonb,
                #{status}, #{attempts}, #{availableAt}, #{createdAt}, #{requestId}, #{traceId}
            )
            """)
    int insertEvent(OutboxEventEntity entity);

    /** 使用 SKIP LOCKED 原子领取一条可中继事件。 */
    @Select(
            """
            WITH picked AS (
                SELECT id
                FROM outbox_event
                WHERE (
                    status = 'PENDING'
                    AND available_at <= #{now}
                    AND attempts < #{maxAttempts}
                ) OR (
                    status = 'PROCESSING'
                    AND locked_at IS NOT NULL
                    AND locked_at < #{staleBefore}
                )
                ORDER BY created_at ASC, id ASC
                LIMIT 1
                FOR UPDATE SKIP LOCKED
            )
            UPDATE outbox_event event
            SET status = 'PROCESSING',
                attempts = event.attempts + 1,
                locked_at = #{now},
                locked_by = #{workerId}
            FROM picked
            WHERE event.id = picked.id
            RETURNING event.id,
                      event.workspace_id,
                      event.aggregate_type,
                      event.aggregate_id,
                      event.event_type,
                      event.payload::text AS payload,
                      event.status,
                      event.attempts,
                      event.available_at,
                      event.created_at, event.request_id, event.trace_id
            """)
    OutboxEventEntity claimNext(
            @Param("workerId") String workerId,
            @Param("now") OffsetDateTime now,
            @Param("staleBefore") OffsetDateTime staleBefore,
            @Param("maxAttempts") int maxAttempts);

    /** 同空间和领取次数更新，旧领取及已发布事件返回零行，禁止重复产生任务副作用。 */
    @Update(
            """
            UPDATE outbox_event
            SET status = 'PUBLISHED',
                published_at = #{now},
                last_error = NULL
            WHERE workspace_id = #{event.workspaceId} AND id = #{event.id}
              AND attempts = #{event.attempts}
              AND status = 'PROCESSING'
            """)
    int markPublished(@Param("event") OutboxEvent event, @Param("now") OffsetDateTime now);

    /** 释放当前领取等待中继，过期领取不能覆盖新的重试。 */
    @Update(
            """
            UPDATE outbox_event
            SET status = 'PENDING',
                available_at = #{availableAt},
                locked_at = NULL,
                locked_by = NULL,
                last_error = #{lastError}
            WHERE workspace_id = #{event.workspaceId} AND id = #{event.id}
              AND attempts = #{event.attempts}
              AND status = 'PROCESSING'
            """)
    int markRetry(
            @Param("event") OutboxEvent event,
            @Param("availableAt") OffsetDateTime availableAt,
            @Param("lastError") String lastError);

    /** 仅当前领取可标记失败，完成事件不可被迟到失败复活。 */
    @Update(
            """
            UPDATE outbox_event
            SET status = 'FAILED',
                last_error = #{lastError},
                locked_at = NULL,
                locked_by = NULL
            WHERE workspace_id = #{event.workspaceId} AND id = #{event.id}
              AND attempts = #{event.attempts}
              AND status = 'PROCESSING'
            """)
    int markFailed(@Param("event") OutboxEvent event, @Param("lastError") String lastError);
}
