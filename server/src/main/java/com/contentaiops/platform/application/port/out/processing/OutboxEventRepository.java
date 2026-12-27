package com.contentaiops.platform.application.port.out.processing;

import com.contentaiops.platform.domain.processing.OutboxEvent;
import java.time.OffsetDateTime;
import java.util.Optional;

/** 事务性 Outbox 事件持久化端口。 */
public interface OutboxEventRepository {
    /** 在业务事务内追加事件。 */
    void append(OutboxEvent event);

    /** 领取下一条待中继或租约已过期的事件，并递增尝试次数。 */
    Optional<OutboxEvent> claimNext(String workerId, OffsetDateTime now, OffsetDateTime staleBefore, int maxAttempts);

    /** 同空间、同领取次数且仍处理中才标记完成；返回 false 时不得创建或重置任务。 */
    boolean markPublished(OutboxEvent event, OffsetDateTime now);

    /** 仅当前领取可释放重试，迟到失败不能覆盖新领取。 */
    void markRetry(OutboxEvent event, OffsetDateTime availableAt, String lastError);

    /** 仅当前领取可标记永久失败，已完成或过期领取保持原状态。 */
    void markFailed(OutboxEvent event, String lastError);
}
