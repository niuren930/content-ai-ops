package com.contentaiops.platform.application.processing;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 定时驱动 Outbox 中继与文件安全扫描任务。 */
@Component
@ConditionalOnProperty(
        name = "content-ai-ops.processing.scheduling-enabled",
        havingValue = "true",
        matchIfMissing = true)
public class FileProcessingScheduler {
    private static final Logger log = LoggerFactory.getLogger(FileProcessingScheduler.class);
    private static final int BATCH_SIZE = 20;

    private final FileProcessingCoordinator coordinator;

    /** 创建调度器并注入处理协调器。 */
    public FileProcessingScheduler(FileProcessingCoordinator coordinator) {
        this.coordinator = coordinator;
    }

    /** 按配置间隔拉取并处理有限批次，异常不会终止后续调度。 */
    @Scheduled(fixedDelayString = "${content-ai-ops.processing.poll-interval-ms:1000}")
    public void poll() {
        try {
            coordinator.runBatch(BATCH_SIZE);
        } catch (RuntimeException exception) {
            log.error("文件异步处理调度轮次失败 error_type={}", exception.getClass().getSimpleName());
        }
    }
}
