package com.contentaiops.platform.infrastructure.monitoring;

import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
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
    /** 以 UTC 自然日计算，距上次成功恢复演练达到九十天时提醒复验。 */
    private static final int DRILL_LIMIT_DAYS = 90;
    /** 手工登记的最近一次通过验收的恢复日期，空值表示尚无记录。 */
    private final String lastDrill;
    /** 统一演练日期的时间基准。 */
    private final Clock clock;
    /** 当前进程的计数，重启后从零开始。 */
    private final MeterRegistry registry;
    /** 与本地存储适配器相同的文件根目录。 */
    private final Path root;
    /** 最近采样的卷总字节，无法采集时不填零。 */
    private volatile double total = Double.NaN;
    /** 最近采样的实际可用字节，无法采集时不填零。 */
    private volatile double usable = Double.NaN;

    /** 注册容量仪表，采样仅查询卷元数据，不打开文件或扫描目录。 */
    public InstanceMetrics(
            MeterRegistry registry,
            @Value("${content-ai-ops.storage.root:./data/files}") String root,
            @Value("${content-ai-ops.monitoring.last-restore-drill:}") String lastDrill,
            Clock clock) {
        this.lastDrill = lastDrill.strip();
        this.clock = clock;
        this.registry = registry;
        this.root = Path.of(root).toAbsolutePath().normalize();
        registry.gauge("content.storage.total.bytes", this, metrics -> metrics.total);
        registry.gauge("content.storage.usable.bytes", this, metrics -> metrics.usable);
    }

    /** 每分钟输出一次累计值，停用或故障时不影响上传、扫描和业务请求。 */
    @Scheduled(fixedDelay = 60000, scheduler = "monitoringScheduler")
    public void report() {
        String volume = "UNKNOWN";
        try {
            if (!Files.isDirectory(root)) {
                if (Files.notExists(root)) throw new java.nio.file.NoSuchFileException("storage");
                throw new IOException("存储目录不可用");
            }
            var store = Files.getFileStore(root);
            long bytes = store.getTotalSpace();
            long available = store.getUsableSpace();
            if (bytes <= 0 || available < 0) throw new IOException("卷容量不可用");
            total = bytes;
            usable = available;
            volume = volumeState(bytes, available);
        } catch (IOException | SecurityException e) {
            total = usable = Double.NaN;
            // 目录丢失时不使用父目录的磁盘容量冒充目标卷。
            if (e instanceof java.nio.file.NoSuchFileException) volume = "MISSING";
        }
        var entry = "OK".equals(volume) ? LOG.atInfo() : LOG.atWarn();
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
        reportDrill();
    }

    /** 可用空间恰好为一成时仍正常，只有低于该边界才提示扩容。 */
    static String volumeState(long totalBytes, long usableBytes) {
        return usableBytes < totalBytes * LOW_SPACE_RATIO ? "LOW" : "OK";
    }

    /** 仅接受真实的日期，配置错误不能泄漏原始输入或影响其他指标。 */
    private void reportDrill() {
        if (lastDrill.isEmpty()) {
            LOG.warn("event=restore_drill state=MISSING");
            return;
        }
        try {
            LocalDate date = LocalDate.parse(lastDrill);
            long days = ChronoUnit.DAYS.between(date, LocalDate.now(clock.withZone(ZoneOffset.UTC)));
            if (days >= 0) {
                boolean overdue = days >= DRILL_LIMIT_DAYS;
                var entry = overdue ? LOG.atWarn() : LOG.atInfo();
                entry.log("event=restore_drill state={} date={} age_days={}", overdue ? "OVERDUE" : "OK", date, days);
                return;
            }
        } catch (DateTimeParseException ignored) {
            // 与未来日期统一处理，避免输出可能误填的敏感值。
        }
        LOG.warn("event=restore_drill state=INVALID");
    }

    /** 合并固定种类的计数，不采集用户或工作空间维度。 */
    private long count(String name, String... tags) {
        return (long) registry.find(name).tags(tags).counters().stream()
                .mapToDouble(io.micrometer.core.instrument.Counter::count)
                .sum();
    }
}
