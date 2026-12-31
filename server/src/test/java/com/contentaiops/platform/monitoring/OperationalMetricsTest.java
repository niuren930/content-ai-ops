package com.contentaiops.platform.monitoring;

import static org.assertj.core.api.Assertions.assertThat;

import com.contentaiops.platform.domain.audit.AuditOutcome;
import com.contentaiops.platform.domain.processing.OutboxEvent;
import com.contentaiops.platform.infrastructure.monitoring.OperationalMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 计数必须等到真实提交，回滚或未提交不得污染指标。 */
@org.junit.jupiter.api.extension.ExtendWith(org.springframework.boot.test.system.OutputCaptureExtension.class)
class OperationalMetricsTest {
    /** 目录未创建时不能虚报零容量，采集成功后不能把路径或追踪敏感值写入摘要。 */
    @Test
    void volumeSummaryHasNoStoragePath(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path directory,
            org.springframework.boot.test.system.CapturedOutput output)
            throws Exception {
        var registry = new SimpleMeterRegistry();
        var root = directory.resolve("secret-storage-marker");
        var sampler = new com.contentaiops.platform.infrastructure.monitoring.InstanceMetrics(
                registry, root.toString(), "", java.time.Clock.systemUTC());
        sampler.report();
        assertThat(registry.get("content.storage.usable.bytes").gauge().value()).isNaN();
        java.nio.file.Files.createDirectory(root);
        var metrics = new OperationalMetrics(registry);
        metrics.audit(AuditOutcome.SUCCESS);
        var event = OutboxEvent.fileUploaded(UUID.randomUUID(), UUID.randomUUID(), OffsetDateTime.now())
                .withTrace("unsafe secret-marker", "trace-safe");
        metrics.outbox(event, "FAILED");
        sampler.report();
        assertThat(registry.get("content.storage.total.bytes").gauge().value()).isPositive();
        assertThat(registry.get("content.storage.usable.bytes").gauge().value()).isNotNegative();
        assertThat(output.getAll())
                .contains(
                        "event=instance_metrics",
                        "audit_success=1",
                        "task_failed=1",
                        "request_id=UNKNOWN trace_id=trace-safe")
                .doesNotContain("secret-storage-marker", "secret-marker");
    }

    /** 验证提交前后、标签边界和回滚。 */
    @Test
    void countersOnlyObserveCommittedTransitions() {
        var registry = new SimpleMeterRegistry();
        var metrics = new OperationalMetrics(registry);
        var event = OutboxEvent.fileUploaded(UUID.randomUUID(), UUID.randomUUID(), OffsetDateTime.now());
        TransactionSynchronizationManager.initSynchronization();
        try {
            metrics.audit(AuditOutcome.DENIED);
            metrics.outbox(event, "RETRY");
            assertThat(registry.getMeters()).isEmpty();
            TransactionSynchronizationManager.getSynchronizations().forEach(s -> s.afterCommit());
            assertThat(registry.get("content.audit.events")
                            .tag("outcome", "DENIED")
                            .counter()
                            .count())
                    .isEqualTo(1);
            assertThat(registry.get("content.task.transitions")
                            .tags("kind", "OUTBOX", "state", "RETRY")
                            .counter()
                            .count())
                    .isEqualTo(1);
            metrics.audit(AuditOutcome.SUCCESS);
            TransactionSynchronizationManager.getSynchronizations().forEach(s -> s.afterCompletion(1));
            assertThat(registry.find("content.audit.events")
                            .tag("outcome", "SUCCESS")
                            .counter())
                    .isNull();
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }
}
