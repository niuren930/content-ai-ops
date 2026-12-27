package com.contentaiops.platform.application.processing;

import com.contentaiops.platform.domain.processing.OutboxEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** 将事务性 Outbox 事件拆分为独立领取、发布与失败记录事务。 */
@Service
public class OutboxRelayService {
    private static final Logger log = LoggerFactory.getLogger(OutboxRelayService.class);

    private final OutboxEventClaimService claims;
    private final OutboxEventDispatchService dispatch;
    private final ProcessingPolicy policy;

    /** 创建 Outbox 中继服务并注入领取、发布服务与策略。 */
    public OutboxRelayService(
            OutboxEventClaimService claims, OutboxEventDispatchService dispatch, ProcessingPolicy policy) {
        this.claims = claims;
        this.dispatch = dispatch;
        this.policy = policy;
    }

    /** 领取并中继下一条事件；失败记录在独立事务中持久化，避免回滚丢失尝试次数。 */
    public boolean relayNext(String workerId) {
        OutboxEvent event = claims.claimNext(workerId).orElse(null);
        if (event == null) {
            return false;
        }
        if (event.attempts() > policy.outboxMaxAttempts()) {
            dispatch.recordFailure(event, "Outbox 中继超过最大尝试次数");
            return true;
        }
        try {
            dispatch.publish(event);
        } catch (RuntimeException exception) {
            String error = safeError(exception);
            try {
                dispatch.recordFailure(event, error);
            } catch (RuntimeException recordFailure) {
                log.error(
                        "记录 Outbox 中继失败状态异常 eventId={} requestId={} traceId={}",
                        event.id(),
                        event.requestId(),
                        event.traceId(),
                        recordFailure);
            }
        }
        return true;
    }

    /** 生成非空且不暴露异常栈的错误摘要。 */
    private String safeError(RuntimeException exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? exception.getClass().getSimpleName() : message;
    }
}
