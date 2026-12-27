package com.contentaiops.platform.infrastructure.monitoring;

import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 通过私有运维日志输出实例计数与文件卷容量，不向空间成员泄露共享卷信息。 */
@Component
@ConditionalOnProperty(name = "content-ai-ops.monitoring.summary-enabled", havingValue = "true", matchIfMissing = true)
public class InstanceMetrics {
    /** 运维采集只使用固定字段，不写入存储路径。 */
    private static final Logger LOG = LoggerFactory.getLogger(InstanceMetrics.class);
    /** 共享卷可用空间不足一成时提示扩容。 */
    private static final double LOW_SPACE_RATIO = 0.1;
    /** 当前进程的计数，重启后从零开始。 */
    private final MeterRegistry registry;
    /** 与本地存储适配器相同的文件根目录。 */
    private final Path root;
    /** 最近采样的卷总字节，无法采集时不填零。 */
    private volatile double total = Double.NaN;
    /** 最近采样的实际可用字节，无法采集时不填零。 */
    private volatile double usable = Double.NaN;

    /** 注册容量仪表，采样仅查询卷元数据，不打开文件或扫描目录。 */
    public InstanceMetrics(MeterRegistry registry, @Value("${content-ai-ops.storage.root:./data/files}") String root) {
        this.registry = registry;
        this.root = Path.of(root).toAbsolutePath().normalize();
        registry.gauge("content.storage.total.bytes", this, metrics -> metrics.total);
        registry.gauge("content.storage.usable.bytes", this, metrics -> metrics.usable);
    }

    /** 每分钟输出一次累计值，停用或故障时不影响上传、扫描和业务请求。 */
    @Scheduled(fixedDelay = 60000)
    public void report() {
        String volume = "UNKNOWN";
        try {
            var store = Files.getFileStore(root);
            long bytes = store.getTotalSpace();
            long available = store.getUsableSpace();
            total = bytes;
            usable = available;
            volume = available < bytes * LOW_SPACE_RATIO ? "LOW" : "OK";
        } catch (IOException | SecurityException e) {
            total = usable = Double.NaN;
            // 本地存储首次写入时才创建目录，不用父目录的磁盘容量冒充目标卷。
            if (e instanceof java.nio.file.NoSuchFileException) volume = "MISSING";
        }
        var entry = "LOW".equals(volume) || "UNKNOWN".equals(volume) ? LOG.atWarn() : LOG.atInfo();
        entry.log(
                "event=instance_metrics volume={} total_bytes={} usable_bytes={} audit_success={} audit_denied={} task_failed={} retry_scheduled={} retries={}",
                volume,
                total,
                usable,
                count("content.audit.events", "outcome", "SUCCESS"),
                count("content.audit.events", "outcome", "DENIED"),
                count("content.task.transitions", "state", "FAILED"),
                count("content.task.transitions", "state", "RETRY"),
                count("content.task.retries"));
    }

    /** 合并固定种类的计数，不采集用户或工作空间维度。 */
    private long count(String name, String... tags) {
        return (long) registry.find(name).tags(tags).counters().stream()
                .mapToDouble(io.micrometer.core.instrument.Counter::count)
                .sum();
    }
}
