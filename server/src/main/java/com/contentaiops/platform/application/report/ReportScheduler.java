package com.contentaiops.platform.application.report;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 定期处理报告和回收未确认预览。 */
@Component
@ConditionalOnProperty(
        name = "content-ai-ops.processing.scheduling-enabled",
        havingValue = "true",
        matchIfMissing = true)
public class ReportScheduler {
    /** 后台用例。 */
    private final ReportWorker worker;
    /** 注入定期处理报告和回收未确认预览所需依赖。 */
    public ReportScheduler(ReportWorker worker) {
        this.worker = worker;
    }
    /** 限定每轮取量，避免长期占用业务线程。 */
    private static final int BATCH = 4;
    /** 空闲时每两秒查询一次。 */
    @Scheduled(fixedDelay = 2000, scheduler = "taskScheduler")
    public void poll() {
        for (int i = 0; i < BATCH; i++) if (!worker.runOne()) break;
    }
    /** 每分钟清理一次，确认仍按真实截止时间判断。 */
    @Scheduled(fixedDelay = 60000, scheduler = "taskScheduler")
    public void clean() {
        worker.clean();
    }
}
