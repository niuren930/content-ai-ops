package com.contentaiops.platform.application.processing;

import com.contentaiops.platform.application.port.out.file.FileStorage;
import com.contentaiops.platform.application.port.out.security.MalwareScanResult;
import com.contentaiops.platform.application.port.out.security.MalwareScanner;
import java.io.IOException;
import java.io.InputStream;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 文件异步处理协调器。
 *
 * <p>数据库领取与提交均位于短事务，恶意内容扫描 I/O 在事务外执行，避免慢扫描长期占用数据库连接。
 */
@Service
public class FileProcessingCoordinator {
    private static final Logger log = LoggerFactory.getLogger(FileProcessingCoordinator.class);

    private final OutboxRelayService outboxRelay;
    private final ProcessingTaskClaimService taskClaims;
    private final ProcessingCompletionService completions;
    private final FileStorage storage;
    private final MalwareScanner scanner;
    private final String workerId = "worker-" + UUID.randomUUID();

    /** 创建处理协调器并注入中继、领取、完成、存储与扫描端口。 */
    public FileProcessingCoordinator(
            OutboxRelayService outboxRelay,
            ProcessingTaskClaimService taskClaims,
            ProcessingCompletionService completions,
            FileStorage storage,
            MalwareScanner scanner) {
        this.outboxRelay = outboxRelay;
        this.taskClaims = taskClaims;
        this.completions = completions;
        this.storage = storage;
        this.scanner = scanner;
    }

    /** 最多执行指定数量的中继或扫描动作，供调度器和测试使用。 */
    public int runBatch(int maxActions) {
        int actions = 0;
        while (actions < maxActions) {
            ProcessingRun run = runOnce();
            if (!run.didWork()) {
                break;
            }
            actions += 1;
        }
        return actions;
    }

    /** 执行一次“中继一条事件 + 处理一条任务”的循环。 */
    public ProcessingRun runOnce() {
        boolean relayed = outboxRelay.relayNext(workerId);
        // 引擎或原件卷离线仍可将上传事件转为待扫描任务，禁止在不可用期间领取并消耗重试次数。
        if (!scanner.ready() || !storage.readable()) return new ProcessingRun(relayed, false);
        Optional<ScanWork> claimed = taskClaims.claimAndStart();
        if (claimed.isEmpty()) {
            return new ProcessingRun(relayed, false);
        }
        ScanWork work = claimed.get();
        MalwareScanResult scanResult = scan(work);
        if (scanResult == null) {
            return new ProcessingRun(relayed, true);
        }
        try {
            completions.complete(work, scanResult);
        } catch (RuntimeException completionFailure) {
            log.error(
                    "提交文件扫描结果失败 task_id={} request_id={} trace_id={} error_type={}",
                    work.task().id(),
                    work.task().requestId(),
                    work.task().traceId(),
                    completionFailure.getClass().getSimpleName());
        }
        return new ProcessingRun(relayed, true);
    }

    /** 在事务外读取并扫描内容，失败时转入任务重试；成功时返回扫描结果。 */
    private MalwareScanResult scan(ScanWork work) {
        try (InputStream content = storage.open(work.file().objectKey())) {
            return scanner.scan(content);
        } catch (IOException | RuntimeException exception) {
            String error = exception.getClass().getSimpleName();
            log.warn(
                    "文件安全扫描失败 fileId={} task_id={} request_id={} trace_id={} error_type={}",
                    work.file().id(),
                    work.task().id(),
                    work.task().requestId(),
                    work.task().traceId(),
                    error);
            try {
                completions.fail(work, error, scanner.engine());
            } catch (RuntimeException completionFailure) {
                log.error(
                        "记录文件扫描失败状态时发生异常 task_id={} request_id={} trace_id={} error_type={}",
                        work.task().id(),
                        work.task().requestId(),
                        work.task().traceId(),
                        completionFailure.getClass().getSimpleName());
            }
        }
        return null;
    }
}
