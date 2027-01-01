package com.contentaiops.platform.infrastructure.config;

import com.contentaiops.platform.application.file.TextIndexPolicy;
import com.contentaiops.platform.application.processing.ProcessingPolicy;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** 注册异步处理策略并开启定时任务调度。 */
@Configuration
@EnableScheduling
public class ProcessingConfiguration {
    /** 保留业务调度的单线程执行顺序，避免增加监控调度器后改变默认注入。 */
    @Bean
    public ThreadPoolTaskScheduler taskScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix("business-");
        scheduler.setErrorHandler(ProcessingConfiguration::logScheduledFailure);
        return scheduler;
    }

    /** 文本索引按单线程运行，不占用扫描和业务定时任务线程。 */
    @Bean
    public ThreadPoolTaskScheduler textIndexScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix("text-index-");
        scheduler.setErrorHandler(ProcessingConfiguration::logScheduledFailure);
        return scheduler;
    }

    /** 向量推理独立于原件扫描和正文提取，默认关闭时不调度。 */
    @Bean
    public ThreadPoolTaskScheduler semanticScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix("semantic-index-");
        scheduler.setErrorHandler(ProcessingConfiguration::logScheduledFailure);
        return scheduler;
    }

    /** 数据库与文件卷、扫描引擎、实例摘要各可独立运行，慢依赖不阻塞业务调度。 */
    @Bean
    public ThreadPoolTaskScheduler monitoringScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(3);
        scheduler.setThreadNamePrefix("monitoring-");
        scheduler.setErrorHandler(ProcessingConfiguration::logScheduledFailure);
        return scheduler;
    }

    /** 处理采集或业务轮次未捕获的故障，避免调度框架输出底层消息、SQL 参数及长堆栈。 */
    private static void logScheduledFailure(Throwable failure) {
        org.slf4j.LoggerFactory.getLogger(ProcessingConfiguration.class)
                .error(
                        "event=scheduled_failure error_type={}",
                        failure.getClass().getSimpleName());
    }

    /** 只读取部署方提供的本地图像识别开关，默认关闭。 */
    @Bean
    public TextIndexPolicy textIndexPolicy(@Value("${content-ai-ops.processing.ocr-enabled:false}") boolean ocr) {
        return new TextIndexPolicy(ocr);
    }

    /** 创建 Outbox 与任务重试策略。 */
    @Bean
    public ProcessingPolicy processingPolicy(
            @Value("${content-ai-ops.processing.outbox-max-attempts:5}") int outboxMaxAttempts,
            @Value("${content-ai-ops.processing.task-max-attempts:3}") int taskMaxAttempts,
            @Value("${content-ai-ops.processing.task-lease-seconds:300}") long leaseSeconds) {
        return new ProcessingPolicy(outboxMaxAttempts, taskMaxAttempts, Duration.ofSeconds(leaseSeconds));
    }
}
