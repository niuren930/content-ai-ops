package com.contentaiops.platform.infrastructure.monitoring;

import com.contentaiops.platform.domain.audit.AuditOutcome;
import com.contentaiops.platform.domain.processing.OutboxEvent;
import com.contentaiops.platform.infrastructure.persistence.entity.ProcessingTaskEntity;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 只统计已提交的状态迁移，追踪标识仅进入日志，禁止作为指标标签。 */
@Component
public class OperationalMetrics {
    /** 任务日志不读取载荷、用户、文件或错误字段。 */
    private static final Logger LOG = LoggerFactory.getLogger(OperationalMetrics.class);
    /** 历史数据库中的非法追踪标识同样不能注入日志。 */
    private static final Pattern SAFE = Pattern.compile("[A-Za-z0-9._:-]{1,128}");
    /** 复用应用内的 Micrometer 注册表。 */
    private final MeterRegistry registry;

    /** 指标只用固定标签，避免按租户或对象无限创建时间序列。 */
    public OperationalMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    /** 审计计数和独立拒绝事务各自绑定实际提交。 */
    public void audit(AuditOutcome outcome) {
        committed(() -> registry.counter("content.audit.events", "outcome", outcome.name())
                .increment());
    }

    /** 记录中继任务当前领取次数。 */
    public void outbox(OutboxEvent event, String state) {
        task("OUTBOX", state, event.id(), event.attempts(), event.requestId(), event.traceId());
    }

    /** UPDATE RETURNING 未命中时不能虚报成功或失败。 */
    public void scan(ProcessingTaskEntity row, String state) {
        if (row != null) task("SCAN", state, row.getId(), row.getAttempts(), row.getRequestId(), row.getTraceId());
    }

    /** 同一次领取的开始和最终结果共享尝试序号。 */
    private void task(String kind, String state, UUID id, int attempt, String request, String trace) {
        committed(() -> {
            registry.counter("content.task.transitions", "kind", kind, "state", state)
                    .increment();
            if ("STARTED".equals(state) && attempt > 1)
                registry.counter("content.task.retries", "kind", kind).increment();
            var entry = "FAILED".equals(state) || "RETRY".equals(state) ? LOG.atWarn() : LOG.atInfo();
            entry.log(
                    "event=task kind={} state={} task_id={} attempt={} request_id={} trace_id={}",
                    kind,
                    state,
                    id,
                    attempt,
                    safe(request),
                    safe(trace));
        });
    }

    /** 标识缺失或格式异常只记录固定占位符。 */
    private String safe(String id) {
        return id != null && SAFE.matcher(id).matches() ? id : "UNKNOWN";
    }

    /** 回滚时不计数；事务外执行的独立语句已经提交。 */
    private void committed(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            /** 观测注册表故障不可使已提交业务被客户端误判为失败。 */
            @Override
            public void afterCommit() {
                try {
                    action.run();
                } catch (RuntimeException failure) {
                    LOG.warn(
                            "event=metrics_failed error_type={}",
                            failure.getClass().getSimpleName());
                }
            }
        });
    }
}
