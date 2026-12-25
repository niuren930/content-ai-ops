package com.contentaiops.platform.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.OutboxEventEntity;
import java.time.OffsetDateTime;
import java.util.UUID;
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
                status, attempts, available_at, created_at
            ) VALUES (
                #{id}, #{workspaceId}, #{aggregateType}, #{aggregateId}, #{eventType}, #{payload}::jsonb,
                #{status}, #{attempts}, #{availableAt}, #{createdAt}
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
                      event.created_at
            """)
    OutboxEventEntity claimNext(
            @Param("workerId") String workerId,
            @Param("now") OffsetDateTime now,
            @Param("staleBefore") OffsetDateTime staleBefore,
            @Param("maxAttempts") int maxAttempts);

    /** 将已领取事件标记为成功中继。 */
    @Update(
            """
            UPDATE outbox_event
            SET status = 'PUBLISHED',
                published_at = #{now},
                last_error = NULL
            WHERE id = #{eventId}
              AND status = 'PROCESSING'
            """)
    int markPublished(@Param("eventId") UUID eventId, @Param("now") OffsetDateTime now);

    /** 释放事件等待再次中继。 */
    @Update(
            """
            UPDATE outbox_event
            SET status = 'PENDING',
                available_at = #{availableAt},
                locked_at = NULL,
                locked_by = NULL,
                last_error = #{lastError}
            WHERE id = #{eventId}
              AND status = 'PROCESSING'
            """)
    int markRetry(
            @Param("eventId") UUID eventId,
            @Param("availableAt") OffsetDateTime availableAt,
            @Param("lastError") String lastError);

    /** 将超过重试上限的事件标记为失败。 */
    @Update(
            """
            UPDATE outbox_event
            SET status = 'FAILED',
                last_error = #{lastError},
                locked_at = NULL,
                locked_by = NULL
            WHERE id = #{eventId}
              AND status = 'PROCESSING'
            """)
    int markFailed(@Param("eventId") UUID eventId, @Param("lastError") String lastError);
}
