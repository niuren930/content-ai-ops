package com.contentaiops.platform.application.port.out.processing;

import com.contentaiops.platform.domain.processing.OutboxEvent;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

/** 事务性 Outbox 事件持久化端口。 */
public interface OutboxEventRepository {
    /** 在业务事务内追加事件。 */
    void append(OutboxEvent event);

    /** 领取下一条待中继或租约已过期的事件，并递增尝试次数。 */
    Optional<OutboxEvent> claimNext(String workerId, OffsetDateTime now, OffsetDateTime staleBefore, int maxAttempts);

    /** 将事件标记为中继完成。 */
    void markPublished(UUID eventId, OffsetDateTime now);

    /** 将事件释放为待重试状态。 */
    void markRetry(UUID eventId, OffsetDateTime availableAt, String lastError);

    /** 将超过重试上限的事件标记为永久失败。 */
    void markFailed(UUID eventId, String lastError);
}
