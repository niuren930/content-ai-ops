package com.contentaiops.platform.application.port.out.processing;

import com.contentaiops.platform.domain.processing.ProcessingTask;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 文件异步处理任务持久化端口。 */
public interface ProcessingTaskRepository {
    /** 幂等创建任务；相同工作空间、文件与类型的任务只存在一条。 */
    ProcessingTask createOrGet(ProcessingTask task);

    /** 领取下一条待处理或租约已过期的任务。 */
    Optional<ProcessingTask> claimNext(OffsetDateTime now, OffsetDateTime leaseBefore);

    /** 将租约过期且已达最大尝试次数的任务标记为失败并返回。 */
    List<ProcessingTask> failExpiredExhausted(OffsetDateTime now, OffsetDateTime leaseBefore);

    /** 标记任务成功完成。 */
    void markCompleted(UUID taskId, OffsetDateTime now);

    /** 标记任务等待下一次重试。 */
    void markRetry(UUID taskId, OffsetDateTime availableAt, String lastError);

    /** 标记任务超过重试上限后失败。 */
    void markFailed(UUID taskId, OffsetDateTime now, String lastError);
}
