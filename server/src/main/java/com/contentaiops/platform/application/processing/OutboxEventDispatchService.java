package com.contentaiops.platform.application.processing;

import com.contentaiops.platform.application.port.out.processing.OutboxEventRepository;
import com.contentaiops.platform.application.port.out.processing.ProcessingTaskRepository;
import com.contentaiops.platform.domain.processing.OutboxEvent;
import com.contentaiops.platform.domain.processing.ProcessingTask;
import java.time.Clock;
import java.time.OffsetDateTime;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 在独立事务中发布 Outbox 事件或记录失败重试。 */
@Service
public class OutboxEventDispatchService {
    private static final String FILE_UPLOADED_EVENT = "FILE_UPLOADED";
    private static final String FILE_AGGREGATE = "FileObject";

    private final OutboxEventRepository outbox;
    private final ProcessingTaskRepository tasks;
    private final ProcessingPolicy policy;
    private final Clock clock;

    /** 创建 Outbox 发布服务并注入仓储、策略与时钟。 */
    public OutboxEventDispatchService(
            OutboxEventRepository outbox, ProcessingTaskRepository tasks, ProcessingPolicy policy, Clock clock) {
        this.outbox = outbox;
        this.tasks = tasks;
        this.policy = policy;
        this.clock = clock;
    }

    /** 将已领取事件转换为幂等扫描任务并标记发布。 */
    @Transactional
    public void publish(OutboxEvent event) {
        OffsetDateTime now = OffsetDateTime.now(clock);
        if (!FILE_AGGREGATE.equals(event.aggregateType()) || !FILE_UPLOADED_EVENT.equals(event.eventType())) {
            throw new IllegalArgumentException("不支持的 Outbox 事件类型：" + event.eventType());
        }
        // 先取得当前领取的状态更新权，再创建任务；两者同事务回滚，重复事件不能重置终态失败任务。
        if (!outbox.markPublished(event, now)) return;
        tasks.createOrGet(
                ProcessingTask.securityScan(event.workspaceId(), event.aggregateId(), now, policy.taskMaxAttempts())
                        .withTrace(event.requestId(), event.traceId()));
    }

    /** 在独立事务中记录失败，达到上限时永久失败，否则按退避时间重试。 */
    @Transactional
    public void recordFailure(OutboxEvent event, String error) {
        OffsetDateTime now = OffsetDateTime.now(clock);
        if (event.attempts() >= policy.outboxMaxAttempts()) {
            outbox.markFailed(event, error);
        } else {
            outbox.markRetry(event, now.plusSeconds(5L * event.attempts()), error);
        }
    }
}
