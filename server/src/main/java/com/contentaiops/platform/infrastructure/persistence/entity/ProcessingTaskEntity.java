package com.contentaiops.platform.infrastructure.persistence.entity;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 文件处理任务持久化实体，对应 file_processing_task 表。 */
public class ProcessingTaskEntity {
    /** 任务主键。 */
    private UUID id;
    /** 所属工作空间 ID。 */
    private UUID workspaceId;
    /** 文件对象 ID。 */
    private UUID fileObjectId;
    /** 任务类型。 */
    private String taskType;
    /** 任务状态。 */
    private String status;
    /** 已尝试次数。 */
    private int attempts;
    /** 最大尝试次数。 */
    private int maxAttempts;
    /** 下次可领取时间。 */
    private OffsetDateTime availableAt;
    /** 最近开始处理时间。 */
    private OffsetDateTime startedAt;
    /** 完成时间。 */
    private OffsetDateTime finishedAt;
    /** 最近失败原因。 */
    private String lastError;
    /** 创建时间。 */
    private OffsetDateTime createdAt;
    /** 更新时间。 */
    private OffsetDateTime updatedAt;

    /** 获取任务主键。 */
    public UUID getId() {
        return id;
    }

    /** 设置任务主键。 */
    public void setId(UUID id) {
        this.id = id;
    }

    /** 获取工作空间 ID。 */
    public UUID getWorkspaceId() {
        return workspaceId;
    }

    /** 设置工作空间 ID。 */
    public void setWorkspaceId(UUID workspaceId) {
        this.workspaceId = workspaceId;
    }

    /** 获取文件对象 ID。 */
    public UUID getFileObjectId() {
        return fileObjectId;
    }

    /** 设置文件对象 ID。 */
    public void setFileObjectId(UUID fileObjectId) {
        this.fileObjectId = fileObjectId;
    }

    /** 获取任务类型。 */
    public String getTaskType() {
        return taskType;
    }

    /** 设置任务类型。 */
    public void setTaskType(String taskType) {
        this.taskType = taskType;
    }

    /** 获取任务状态。 */
    public String getStatus() {
        return status;
    }

    /** 设置任务状态。 */
    public void setStatus(String status) {
        this.status = status;
    }

    /** 获取已尝试次数。 */
    public int getAttempts() {
        return attempts;
    }

    /** 设置已尝试次数。 */
    public void setAttempts(int attempts) {
        this.attempts = attempts;
    }

    /** 获取最大尝试次数。 */
    public int getMaxAttempts() {
        return maxAttempts;
    }

    /** 设置最大尝试次数。 */
    public void setMaxAttempts(int maxAttempts) {
        this.maxAttempts = maxAttempts;
    }

    /** 获取下次可领取时间。 */
    public OffsetDateTime getAvailableAt() {
        return availableAt;
    }

    /** 设置下次可领取时间。 */
    public void setAvailableAt(OffsetDateTime availableAt) {
        this.availableAt = availableAt;
    }

    /** 获取开始处理时间。 */
    public OffsetDateTime getStartedAt() {
        return startedAt;
    }

    /** 设置开始处理时间。 */
    public void setStartedAt(OffsetDateTime startedAt) {
        this.startedAt = startedAt;
    }

    /** 获取完成时间。 */
    public OffsetDateTime getFinishedAt() {
        return finishedAt;
    }

    /** 设置完成时间。 */
    public void setFinishedAt(OffsetDateTime finishedAt) {
        this.finishedAt = finishedAt;
    }

    /** 获取最近失败原因。 */
    public String getLastError() {
        return lastError;
    }

    /** 设置最近失败原因。 */
    public void setLastError(String lastError) {
        this.lastError = lastError;
    }

    /** 获取创建时间。 */
    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    /** 设置创建时间。 */
    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }

    /** 获取更新时间。 */
    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    /** 设置更新时间。 */
    public void setUpdatedAt(OffsetDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
    /** 发起当前处理流程的请求标识，历史数据允许为空。 */
    private String requestId;
    /** 发起当前处理流程的链路标识，重试时保持。 */
    private String traceId;
    /** 获取原请求标识。 */
    public String getRequestId() {
        return requestId;
    }
    /** 设置原请求标识。 */
    public void setRequestId(String requestId) {
        this.requestId = requestId;
    }
    /** 获取原链路标识。 */
    public String getTraceId() {
        return traceId;
    }
    /** 设置原链路标识。 */
    public void setTraceId(String traceId) {
        this.traceId = traceId;
    }
}
