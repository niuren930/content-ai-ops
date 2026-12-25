package com.contentaiops.platform.application.processing;

import com.contentaiops.platform.application.port.out.processing.OutboxEventRepository;
import com.contentaiops.platform.domain.processing.OutboxEvent;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 在独立短事务中领取并提交 Outbox 事件尝试次数。 */
@Service
public class OutboxEventClaimService {
    private final OutboxEventRepository outbox;
    private final ProcessingPolicy policy;
    private final Clock clock;

    /** 创建 Outbox 领取服务并注入仓储、策略与时钟。 */
    public OutboxEventClaimService(OutboxEventRepository outbox, ProcessingPolicy policy, Clock clock) {
        this.outbox = outbox;
        this.policy = policy;
        this.clock = clock;
    }

    /** 原子领取下一条事件。 */
    @Transactional
    public Optional<OutboxEvent> claimNext(String workerId) {
        OffsetDateTime now = OffsetDateTime.now(clock);
        return outbox.claimNext(workerId, now, now.minus(policy.taskLease()), policy.outboxMaxAttempts());
    }
}
