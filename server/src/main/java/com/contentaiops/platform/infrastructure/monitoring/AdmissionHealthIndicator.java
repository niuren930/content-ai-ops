package com.contentaiops.platform.infrastructure.monitoring;

import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import javax.sql.DataSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 流量接入只依赖数据库和原件卷。HTTP 读取快照，不在公开请求中尝试写盘或借用数据库连接。 */
@Component("admissionHealthIndicator")
public final class AdmissionHealthIndicator implements HealthIndicator {
    /** 超过三个采样周期未更新时拒绝继续使用旧的健康结论。 */
    private static final Duration MAX_AGE = Duration.ofSeconds(30);
    /** 数据库驱动的连接校验超时，单位秒，连接池排队另受池配置约束。 */
    private static final int VALIDATION_SECONDS = 2;
    /** 复用实际业务连接池。 */
    private final DataSource database;
    /** 与原件存储完全相同的根目录。 */
    private final Path root;
    /** 统一使用应用时钟测试快照过期。 */
    private final Clock clock;
    /** 一次性发布整份不可变快照，避免并发读取跨轮状态。 */
    private volatile Snapshot latest;

    /** 记录数据库校验完成时间和两个依赖的独立结论，不保存路径或底层异常。 */
    private record Snapshot(Instant sampledAt, boolean database, boolean storage) {}

    /** 注册零标签就绪指标，启动前和采样过期均视为未就绪。 */
    public AdmissionHealthIndicator(
            DataSource database,
            @Value("${content-ai-ops.storage.root:./data/files}") String root,
            Clock clock,
            MeterRegistry registry) {
        this.database = database;
        this.root = Path.of(root).toAbsolutePath().normalize();
        this.clock = clock;
        registry.gauge("content.admission.ready", this, probe -> probe.ready() ? 1 : 0);
    }

    /** 首次、失效和恢复时仅记录固定分类。探测失败不会关闭 API 或终止下一轮采样。 */
    @Scheduled(fixedDelay = 10000, scheduler = "monitoringScheduler")
    public void sample() {
        var previous = latest;
        // 连接池等待可能接近快照有效期。以实际校验完成计时，后续慢盘检查仍计入有效期。
        boolean valid = databaseAvailable();
        var current = new Snapshot(clock.instant(), valid, storageAvailable());
        latest = current;
        if (previous == null
                || previous.database() != current.database()
                || previous.storage() != current.storage()
                || !fresh(previous)) {
            var logger = LoggerFactory.getLogger(AdmissionHealthIndicator.class);
            var entry = ready() ? logger.atInfo() : logger.atWarn();
            entry.log(
                    "event=admission database={} storage={} ready={}",
                    current.database() ? "UP" : "DOWN",
                    current.storage() ? "UP" : "DOWN",
                    ready());
        }
    }

    /** 驱动校验结束立即还连接，不跨磁盘操作持有连接。 */
    private boolean databaseAvailable() {
        try (var connection = database.getConnection()) {
            return connection.isValid(VALIDATION_SECONDS);
        } catch (SQLException | RuntimeException ignored) {
            return false;
        }
    }

    /** 在目标卷创建独立的一字节临时文件，核实写入、读取和删除能力，不触碰业务文件。 */
    private boolean storageAvailable() {
        try {
            if (!Files.isDirectory(root)) return false;
            var probe = Files.createTempFile(root, ".readiness-", ".tmp");
            try {
                Files.write(probe, new byte[] {1});
                try (var input = Files.newInputStream(probe)) {
                    return input.read() == 1 && input.read() == -1;
                }
            } finally {
                Files.deleteIfExists(probe);
            }
        } catch (IOException | RuntimeException ignored) {
            return false;
        }
    }

    /** 时间倒退或长时间没有采样时，等待下一次成功检查。 */
    private boolean fresh(Snapshot snapshot) {
        Duration age = Duration.between(snapshot.sampledAt(), clock.instant());
        return !age.isNegative() && age.compareTo(MAX_AGE) < 0;
    }

    /** 调度停顿时旧的 UP 不能无限期有效。 */
    private boolean ready() {
        var snapshot = latest;
        return snapshot != null && snapshot.database() && snapshot.storage() && fresh(snapshot);
    }

    /** 不向 HTTP 响应传递异常、依赖类型或配置。 */
    @Override
    public Health health() {
        return ready() ? Health.up().build() : Health.down().build();
    }
}
