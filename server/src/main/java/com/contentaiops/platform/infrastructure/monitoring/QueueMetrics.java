package com.contentaiops.platform.infrastructure.monitoring;

import com.contentaiops.platform.application.port.out.security.MalwareScanner;
import com.contentaiops.platform.application.processing.ProcessingPolicy;
import com.contentaiops.platform.infrastructure.mapper.InstanceQueueMapper;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.ToLongFunction;
import java.util.stream.Collectors;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 将后台处理状态与 HTTP 接流量分开，故障时继续提供已授权的可用内容。 */
@Component
@ConditionalOnProperty(name = "content-ai-ops.monitoring.summary-enabled", havingValue = "true", matchIfMissing = true)
public class QueueMetrics {
    /** 与空间监控的最老可领取等待提示一致，单位秒。 */
    private static final long WAIT_LIMIT_SECONDS = 60;
    /** 两个预注册的队列，不使用业务标识作为标签。 */
    private static final List<String> KINDS = List.of("OUTBOX", "SCAN");
    /** 仅读取活动队列汇总。 */
    private final InstanceQueueMapper mapper;
    /** 与领取服务共享租约和尝试上限。 */
    private final ProcessingPolicy policy;
    /** 读取引擎最近的连通性结论。 */
    private final MalwareScanner scanner;
    /** 手动处理模式没有自动消费能力。 */
    private final boolean enabled;
    /** 应用时钟，避免数据库容器时钟偏差。 */
    private final Clock clock;
    /** 两个队列使用同一个采样时刻。空快照代表采样不可用。 */
    private volatile Map<String, InstanceQueueMapper.Sample> snapshot = Map.of();

    /** 固定七条时间序列。即使队列为空也保留其采样。 */
    public QueueMetrics(
            InstanceQueueMapper mapper,
            ProcessingPolicy policy,
            MalwareScanner scanner,
            @Value("${content-ai-ops.processing.scheduling-enabled:true}") boolean enabled,
            Clock clock,
            MeterRegistry registry) {
        this.mapper = mapper;
        this.policy = policy;
        this.scanner = scanner;
        this.enabled = enabled;
        this.clock = clock;
        registry.gauge("content.scanner.ready", this, m -> m.scanner.ready() ? 1 : 0);
        for (String kind : KINDS) {
            register(registry, kind, "content.queue.ready", InstanceQueueMapper.Sample::ready);
            register(registry, kind, "content.queue.oldest.seconds", InstanceQueueMapper.Sample::oldestSeconds);
            register(registry, kind, "content.queue.expired", InstanceQueueMapper.Sample::expired);
        }
    }

    /** 采集失败对外暴露缺值，不把无法查询误报为零积压。 */
    private void register(
            MeterRegistry registry, String kind, String name, ToLongFunction<InstanceQueueMapper.Sample> value) {
        Gauge.builder(name, this, metrics -> {
                    var latest = metrics.snapshot.get(kind);
                    return latest == null ? Double.NaN : value.applyAsLong(latest);
                })
                .tag("kind", kind)
                .register(registry);
    }

    /** 每分钟输出一次固定字段，故障恢复后的下一轮覆盖旧值。 */
    @Scheduled(fixedDelay = 60000, scheduler = "monitoringScheduler")
    public void report() {
        var log = LoggerFactory.getLogger(QueueMetrics.class);
        try {
            var now = OffsetDateTime.now(clock);
            var samples = mapper.sample(now, now.minus(policy.taskLease()), policy.outboxMaxAttempts()).stream()
                    .collect(Collectors.toUnmodifiableMap(InstanceQueueMapper.Sample::kind, sample -> sample));
            if (samples.size() != KINDS.size() || !samples.keySet().containsAll(KINDS))
                throw new IllegalStateException("队列指标不完整");
            snapshot = samples;
            for (String kind : KINDS) {
                var sample = samples.get(kind);
                String state = !enabled
                        ? "DISABLED"
                        : "SCAN".equals(kind) && !scanner.ready()
                                ? "OFFLINE"
                                : sample.expired() > 0 || sample.oldestSeconds() >= WAIT_LIMIT_SECONDS
                                        ? "DEGRADED"
                                        : "OK";
                var entry = "OK".equals(state) ? log.atInfo() : log.atWarn();
                entry.log(
                        "event=queue_metrics kind={} state={} ready={} oldest_seconds={} expired={}",
                        kind,
                        state,
                        sample.ready(),
                        sample.oldestSeconds(),
                        sample.expired());
            }
        } catch (RuntimeException failure) {
            snapshot = Map.of();
            log.warn(
                    "event=queue_metrics state=UNKNOWN error_type={}",
                    failure.getClass().getSimpleName());
        }
    }
}
