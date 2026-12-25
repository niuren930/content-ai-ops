package com.contentaiops.platform.infrastructure.config;

import com.contentaiops.platform.application.processing.ProcessingPolicy;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** 注册异步处理策略并开启定时任务调度。 */
@Configuration
@EnableScheduling
public class ProcessingConfiguration {
    /** 创建 Outbox 与任务重试策略。 */
    @Bean
    public ProcessingPolicy processingPolicy(
            @Value("${content-ai-ops.processing.outbox-max-attempts:5}") int outboxMaxAttempts,
            @Value("${content-ai-ops.processing.task-max-attempts:3}") int taskMaxAttempts,
            @Value("${content-ai-ops.processing.task-lease-seconds:300}") long leaseSeconds) {
        return new ProcessingPolicy(outboxMaxAttempts, taskMaxAttempts, Duration.ofSeconds(leaseSeconds));
    }
}
