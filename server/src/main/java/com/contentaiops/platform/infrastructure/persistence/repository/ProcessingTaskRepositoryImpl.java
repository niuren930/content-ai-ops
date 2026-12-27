package com.contentaiops.platform.infrastructure.persistence.repository;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.port.out.processing.ProcessingTaskRepository;
import com.contentaiops.platform.domain.processing.ProcessingTask;
import com.contentaiops.platform.domain.processing.ProcessingTaskStatus;
import com.contentaiops.platform.domain.processing.ProcessingTaskType;
import com.contentaiops.platform.infrastructure.mapper.ProcessingTaskMapper;
import com.contentaiops.platform.infrastructure.monitoring.OperationalMetrics;
import com.contentaiops.platform.infrastructure.persistence.entity.ProcessingTaskEntity;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

/** 文件处理任务持久化适配器。 */
@Repository
public class ProcessingTaskRepositoryImpl implements ProcessingTaskRepository {
    /** 跟随当前事务提交的低基数观测。 */
    private final OperationalMetrics metrics;

    private final ProcessingTaskMapper mapper;

    /** 创建任务仓储并注入 Mapper。 */
    public ProcessingTaskRepositoryImpl(ProcessingTaskMapper mapper, OperationalMetrics metrics) {
        this.metrics = metrics;
        this.mapper = mapper;
    }

    /** 幂等创建或返回已有任务。 */
    @Override
    public ProcessingTask createOrGet(ProcessingTask task) {
        ProcessingTaskEntity entity = new ProcessingTaskEntity();
        entity.setId(task.id());
        entity.setRequestId(task.requestId());
        entity.setTraceId(task.traceId());
        entity.setWorkspaceId(task.workspaceId());
        entity.setFileObjectId(task.fileObjectId());
        entity.setTaskType(task.taskType().name());
        entity.setStatus(task.status().name());
        entity.setAttempts(task.attempts());
        entity.setMaxAttempts(task.maxAttempts());
        entity.setAvailableAt(task.availableAt());
        entity.setCreatedAt(task.createdAt());
        entity.setUpdatedAt(task.updatedAt());
        int inserted = mapper.insertIgnoreConflict(entity);
        // 唯一键冲突说明任务已存在，若处于终态失败则重置为待重试
        if (inserted == 0) {
            mapper.resetFailedForRetry(
                    task.workspaceId(),
                    task.fileObjectId(),
                    task.taskType().name(),
                    task.maxAttempts(),
                    task.createdAt(),
                    task.requestId(),
                    task.traceId());
        }
        // 回查数据库中的最终任务状态并返回
        ProcessingTaskEntity persisted = mapper.selectOne(
                task.workspaceId(), task.fileObjectId(), task.taskType().name());
        if (persisted == null) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.PROCESSING_TASK_CREATE_FAILED);
        }
        return toDomain(persisted);
    }

    /** 原子领取下一条可处理任务。 */
    @Override
    public Optional<ProcessingTask> claimNext(OffsetDateTime now, OffsetDateTime leaseBefore) {
        var row = mapper.claimNext(now, leaseBefore);
        metrics.scan(row, "STARTED");
        return Optional.ofNullable(row).map(this::toDomain);
    }

    /** 回收租约过期且达到上限的任务。 */
    @Override
    public List<ProcessingTask> failExpiredExhausted(OffsetDateTime now, OffsetDateTime leaseBefore) {
        var expired = mapper.failExpiredExhausted(now, leaseBefore);
        expired.forEach(task -> metrics.scan(task, "FAILED"));
        return expired.stream().map(this::toDomain).toList();
    }

    /** 标记任务完成。 */
    @Override
    public void markCompleted(UUID taskId, OffsetDateTime now) {
        metrics.scan(mapper.markCompleted(taskId, now), "COMPLETED");
    }

    /** 标记任务等待重试。 */
    @Override
    public void markRetry(UUID taskId, OffsetDateTime availableAt, String lastError) {
        metrics.scan(mapper.markRetry(taskId, availableAt, truncateError(lastError)), "RETRY");
    }

    /** 标记任务永久失败。 */
    @Override
    public void markFailed(UUID taskId, OffsetDateTime now, String lastError) {
        metrics.scan(mapper.markFailed(taskId, now, truncateError(lastError)), "FAILED");
    }

    /** 将实体还原为领域任务。 */
    private ProcessingTask toDomain(ProcessingTaskEntity entity) {
        return ProcessingTask.reconstitute(
                        entity.getId(),
                        entity.getWorkspaceId(),
                        entity.getFileObjectId(),
                        ProcessingTaskType.valueOf(entity.getTaskType()),
                        ProcessingTaskStatus.valueOf(entity.getStatus()),
                        entity.getAttempts(),
                        entity.getMaxAttempts(),
                        entity.getAvailableAt(),
                        entity.getStartedAt(),
                        entity.getFinishedAt(),
                        entity.getLastError(),
                        entity.getCreatedAt(),
                        entity.getUpdatedAt())
                .withTrace(entity.getRequestId(), entity.getTraceId());
    }

    /** 将错误摘要限制在数据库字段长度内。 */
    private String truncateError(String error) {
        if (error == null || error.isBlank()) {
            return null;
        }
        return error.length() <= 1000 ? error : error.substring(0, 1000);
    }
}
