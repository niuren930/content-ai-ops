package com.contentaiops.platform.monitoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.contentaiops.platform.application.port.out.security.MalwareScanner;
import com.contentaiops.platform.application.processing.ProcessingPolicy;
import com.contentaiops.platform.domain.processing.OutboxEvent;
import com.contentaiops.platform.infrastructure.mapper.InstanceQueueMapper;
import com.contentaiops.platform.infrastructure.monitoring.AdmissionHealthIndicator;
import com.contentaiops.platform.infrastructure.monitoring.InstanceMetrics;
import com.contentaiops.platform.infrastructure.monitoring.OperationalMetrics;
import com.contentaiops.platform.infrastructure.monitoring.QueueMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.actuate.health.Status;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.env.MockEnvironment;

/** 固定故障边界和恢复语义，确保运维采集不会泄露路径或底层异常值。 */
@ExtendWith(OutputCaptureExtension.class)
class MonitoringRecoveryTest {
    /** 固定 UTC 日期，避免恢复演练的告警阈值随测试日漂移。 */
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-04-01T00:00:00Z"), ZoneOffset.UTC);

    /** 未采样、卷丢失、数据库失败和快照过期都拒绝接流量，恢复后不残留探测文件。 */
    @Test
    void admissionRejectsMissingOrStaleDependencies(@TempDir Path directory, CapturedOutput output) throws Exception {
        var database = mock(DataSource.class);
        var connection = mock(Connection.class);
        when(database.getConnection()).thenReturn(connection);
        when(connection.isValid(2)).thenReturn(true);
        var clock = mock(Clock.class);
        when(clock.instant()).thenReturn(CLOCK.instant());
        var root = directory.resolve("secret-mount-marker");
        var environment = new MockEnvironment();
        environment.setActiveProfiles("production");
        var registry = new SimpleMeterRegistry();
        var storage = new com.contentaiops.platform.infrastructure.config.FileStorageConfiguration()
                .fileStorage(root.toString(), environment);
        assertThat(storage.readable()).isFalse();
        var probe = new AdmissionHealthIndicator(database, root.toString(), clock, registry);
        assertThat(probe.health().getStatus()).isEqualTo(Status.DOWN);
        verifyNoInteractions(database);
        probe.sample();
        assertThat(root).doesNotExist();
        assertThat(probe.health().getStatus()).isEqualTo(Status.DOWN);
        Files.createDirectory(root);
        probe.sample();
        assertThat(root).isEmptyDirectory();
        assertThat(storage.readable()).isTrue();
        assertThat(probe.health().getStatus()).isEqualTo(Status.UP);
        assertThat(registry.get("content.admission.ready").gauge().value()).isOne();
        when(clock.instant()).thenReturn(CLOCK.instant().plusSeconds(30));
        assertThat(probe.health().getStatus()).isEqualTo(Status.DOWN);
        assertThat(registry.get("content.admission.ready").gauge().value()).isZero();
        when(database.getConnection())
                .thenThrow(new SQLException("secret-database-marker"))
                .thenReturn(connection);
        probe.sample();
        assertThat(probe.health().getStatus()).isEqualTo(Status.DOWN);
        probe.sample();
        assertThat(probe.health().getStatus()).isEqualTo(Status.UP);
        verify(connection, times(3)).close();
        Files.delete(root);
        probe.sample();
        assertThat(root).doesNotExist();
        assertThat(probe.health().getStatus()).isEqualTo(Status.DOWN);
        assertThat(output.getAll())
                .contains("database=DOWN storage=UP", "database=UP storage=DOWN")
                .doesNotContain("secret-mount-marker", "secret-database-marker");
    }

    /** 数据库恢复时即使借连接接近超时，新校验结果也应覆盖下一轮间隔。 */
    @Test
    void poolWaitDoesNotAgeTheNewValidation(@TempDir Path root) throws Exception {
        var database = mock(DataSource.class);
        var connection = mock(Connection.class);
        when(connection.isValid(2)).thenReturn(true);
        var now = new java.util.concurrent.atomic.AtomicReference<>(CLOCK.instant());
        var clock = mock(Clock.class);
        when(clock.instant()).thenAnswer(call -> now.get());
        when(database.getConnection()).thenAnswer(call -> {
            now.set(CLOCK.instant().plusSeconds(28));
            return connection;
        });
        var probe = new AdmissionHealthIndicator(database, root.toString(), clock, new SimpleMeterRegistry());
        probe.sample();
        now.set(CLOCK.instant().plusSeconds(38));
        assertThat(probe.health().getStatus()).isEqualTo(Status.UP);
        now.set(CLOCK.instant().plusSeconds(58));
        assertThat(probe.health().getStatus()).isEqualTo(Status.DOWN);
        now.set(CLOCK.instant());
        assertThat(probe.health().getStatus()).isEqualTo(Status.DOWN);
    }

    /** 只注册固定队列，超时和过期分别告警，查询失败不保留旧值或伪造清零。 */
    @Test
    void backlogExpiresAndRecovers(CapturedOutput output) {
        var registry = new SimpleMeterRegistry();
        var mapper = mock(InstanceQueueMapper.class);
        var scanner = mock(MalwareScanner.class);
        when(scanner.ready()).thenReturn(true);
        var now = OffsetDateTime.now(CLOCK);
        var metrics = new QueueMetrics(
                mapper, new ProcessingPolicy(5, 3, Duration.ofMinutes(5)), scanner, true, CLOCK, registry);
        var ready = registry.get("content.queue.ready").tag("kind", "OUTBOX").gauge();
        when(mapper.sample(now, now.minusMinutes(5), 5))
                .thenReturn(List.of(
                        new InstanceQueueMapper.Sample("OUTBOX", 2, 60, 0),
                        new InstanceQueueMapper.Sample("SCAN", 1, 59, 1)))
                .thenThrow(new IllegalStateException("secret-sql-marker"))
                .thenReturn(List.of(
                        new InstanceQueueMapper.Sample("OUTBOX", 0, 0, 0),
                        new InstanceQueueMapper.Sample("SCAN", 1, 59, 0)));
        assertThat(ready.value()).isNaN();
        metrics.report();
        assertThat(ready.value()).isEqualTo(2);
        assertThat(registry.get("content.queue.expired")
                        .tag("kind", "SCAN")
                        .gauge()
                        .value())
                .isOne();
        metrics.report();
        assertThat(ready.value()).isNaN();
        metrics.report();
        assertThat(ready.value()).isZero();
        when(scanner.ready()).thenReturn(false);
        metrics.report();
        assertThat(registry.getMeters()).hasSize(7);
        assertThat(output.getAll())
                .contains(
                        "kind=OUTBOX state=DEGRADED",
                        "kind=SCAN state=DEGRADED",
                        "event=queue_metrics state=UNKNOWN",
                        "kind=OUTBOX state=OK",
                        "kind=SCAN state=OK",
                        "kind=SCAN state=OFFLINE")
                .doesNotContain("secret-sql-marker");
    }

    /** 连续失败按队列分开并在真正完成时恢复，非法状态既不生成新标签也不进日志。 */
    @Test
    void streakAlarmsResetAndLabelsStayBounded(CapturedOutput output) {
        var registry = new SimpleMeterRegistry();
        var metrics = new OperationalMetrics(registry);
        for (int i = 0; i < 200; i++) {
            var event = OutboxEvent.fileUploaded(UUID.randomUUID(), UUID.randomUUID(), OffsetDateTime.now(CLOCK));
            metrics.outbox(event, "secret-state-marker-" + i);
        }
        assertThat(registry.getMeters()).isEmpty();
        var event = OutboxEvent.fileUploaded(UUID.randomUUID(), UUID.randomUUID(), OffsetDateTime.now(CLOCK));
        metrics.outbox(event, "RETRY");
        metrics.outbox(event, "STARTED");
        metrics.outbox(event, "FAILED");
        assertThat(output.getAll()).doesNotContain("event=task_streak");
        metrics.outbox(event, "RETRY");
        metrics.outbox(event, "FAILED");
        metrics.outbox(event, "PUBLISHED");
        assertThat(output.getAll())
                .containsOnlyOnce("event=task_streak kind=OUTBOX state=DEGRADED consecutive=3")
                .containsOnlyOnce("event=task_streak kind=OUTBOX state=RECOVERED previous=4")
                .doesNotContain("secret-state-marker");
    }

    /** 演练日期满九十天即告警，未来或非法输入不可被当作最近成功。 */
    @Test
    void restoreAgeUsesUtcAndDoesNotLogInvalidValues(@TempDir Path root, CapturedOutput output) {
        for (String date : List.of("", "2026-01-01", "2026-01-02", "2026-04-02", "secret-config-marker")) {
            new InstanceMetrics(new SimpleMeterRegistry(), root.toString(), date, CLOCK).report();
        }
        assertThat(output.getAll())
                .contains(
                        "event=restore_drill state=MISSING",
                        "state=OVERDUE date=2026-01-01 age_days=90",
                        "state=OK date=2026-01-02 age_days=89",
                        "event=restore_drill state=INVALID")
                .doesNotContain("secret-config-marker", "2026-04-02");
    }
}
