package com.contentaiops.platform.application.upload;

import com.contentaiops.platform.application.port.out.upload.UploadJobRepository;
import java.time.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 收敛客户端崩溃或断网遗留任务；超时尝试只能重新上传，不续传未知字节。 */
@Component
@ConditionalOnProperty(
        name = "content-ai-ops.processing.scheduling-enabled",
        havingValue = "true",
        matchIfMissing = true)
public class UploadRecoveryScheduler {
    private final UploadJobRepository jobs;
    private final UploadSessionService sessions;
    private final Clock clock;
    /** 注入任务查询与逐项独立事务。 */
    public UploadRecoveryScheduler(UploadJobRepository jobs, UploadSessionService sessions, Clock clock) {
        this.jobs = jobs;
        this.sessions = sessions;
        this.clock = clock;
    }
    /** 每分钟收敛空闲超过三十分钟的任务，一轮最多一百个。 */
    @Scheduled(fixedDelay = 60000)
    public void recover() {
        for (var job : jobs.expired(OffsetDateTime.now(clock).minusMinutes(30))) {
            try {
                sessions.expire(job);
            } catch (RuntimeException error) {
                org.slf4j.LoggerFactory.getLogger(UploadRecoveryScheduler.class)
                        .warn(
                                "上传超时收敛失败 {} error_type={}",
                                job.id(),
                                error.getClass().getSimpleName());
            }
        }
    }
}
