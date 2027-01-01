package com.contentaiops.platform.infrastructure.persistence.repository;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.port.out.upload.UploadJobFilter;
import com.contentaiops.platform.application.port.out.upload.UploadJobRepository;
import com.contentaiops.platform.domain.upload.ConfirmAction;
import com.contentaiops.platform.domain.upload.DuplicateAsset;
import com.contentaiops.platform.domain.upload.UploadBatch;
import com.contentaiops.platform.domain.upload.UploadJob;
import com.contentaiops.platform.domain.upload.UploadJobStatus;
import com.contentaiops.platform.infrastructure.mapper.UploadJobMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.UploadBatchRow;
import com.contentaiops.platform.infrastructure.persistence.entity.UploadJobRow;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Repository;

/** 上传批次与上传任务持久化适配器，所有读写都限定工作空间。 */
@Repository
public class UploadJobRepositoryImpl implements UploadJobRepository {
    /** 单条语句最多绑定标准千行批次的任务数，部署调高导入上限时仍限制参数数量。 */
    private static final int LOCK_BATCH_SIZE = 1000;

    private final UploadJobMapper mapper;

    /** 创建上传任务持久化适配器并注入 Mapper。 */
    public UploadJobRepositoryImpl(UploadJobMapper mapper) {
        this.mapper = mapper;
    }

    /** 获取当前可续传的已核对字节数。 */
    @Override
    public Long receivedPartBytes(UUID ws, UUID id) {
        return mapper.receivedPartBytes(ws, id);
    }
    /** 读取冻结的准备请求大小，原有任务允许空值。 */
    @Override
    public Long declaredSize(UUID workspaceId, UUID jobId) {
        return mapper.declaredSize(workspaceId, jobId);
    }

    /** 大小只写一次，异常重复写入按并发冲突处理。 */
    @Override
    public void recordDeclaredSize(UUID workspaceId, UUID jobId, long declaredSize) {
        if (mapper.recordDeclaredSize(workspaceId, jobId, declaredSize) != 1)
            throw new ApplicationExceptions.Conflict("上传准备请求已经变化，请刷新");
    }

    /** 只允许一次接收内容，返回是否抢占成功。 */
    @Override
    public boolean claimTransfer(UUID workspaceId, UUID jobId) {
        return mapper.claimTransfer(workspaceId, jobId) == 1;
    }
    /** 阶段历史仅在任务鉴权后使用。 */
    @Override
    public List<com.contentaiops.platform.domain.upload.UploadPhase> phases(UUID workspaceId, UUID jobId) {
        return mapper.phases(workspaceId, jobId);
    }
    /** 锁批次时同时校验空间归属。 */
    @Override
    public void lockBatch(UUID workspaceId, UUID batchId) {
        if (mapper.lockBatch(workspaceId, batchId) == null)
            throw new ApplicationExceptions.NotFound(ErrorMessages.UPLOAD_BATCH_NOT_FOUND);
    }
    /** 封闭取消的批次。 */
    @Override
    public void closeBatch(UUID workspaceId, UUID batchId) {
        mapper.closeBatch(workspaceId, batchId);
        mapper.discardBatchParts(workspaceId, batchId);
    }
    /** 查询当前批次是否仍接受文件。 */
    @Override
    public boolean batchClosed(UUID workspaceId, UUID batchId) {
        return mapper.batchClosed(workspaceId, batchId);
    }
    /** 读取需要中断恢复处理的任务。 */
    @Override
    public List<UploadJob> expired(java.time.OffsetDateTime before) {
        return mapper.expired(before).stream().map(this::toDomain).toList();
    }
    /** 创建上传批次。 */
    @Override
    public UploadBatch createBatch(UploadBatch batch) {
        UploadBatchRow row = new UploadBatchRow();
        row.id = batch.id();
        row.workspaceId = batch.workspaceId();
        row.createdBy = batch.createdBy();
        row.createdAt = batch.createdAt();
        mapper.insertBatch(row);
        return batch;
    }

    /** 按工作空间与批次 ID 查找上传批次。 */
    @Override
    public Optional<UploadBatch> findBatch(UUID workspaceId, UUID batchId) {
        return Optional.ofNullable(mapper.findBatch(workspaceId, batchId))
                .map(row -> new UploadBatch(row.id, row.workspaceId, row.createdBy, row.createdAt));
    }

    /** 创建上传任务。 */
    @Override
    public UploadJob create(UploadJob job) {
        mapper.insertJob(toRow(job));
        return job;
    }

    /** 使用乐观锁更新上传任务；并发冲突时抛出业务冲突。 */
    @Override
    public void update(UploadJob job) {
        if (mapper.updateJob(toRow(job)) != 1) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.UPLOAD_JOB_UPDATE_CONFLICT);
        }
    }

    /** 按工作空间与任务 ID 查询。 */
    @Override
    public Optional<UploadJob> findById(UUID workspaceId, UUID jobId) {
        return Optional.ofNullable(mapper.findJob(workspaceId, jobId)).map(this::toDomain);
    }

    /** 按工作空间与任务 ID 查询并锁定任务行。 */
    @Override
    public Optional<UploadJob> lockById(UUID workspaceId, UUID jobId) {
        return Optional.ofNullable(mapper.lockJob(workspaceId, jobId)).map(this::toDomain);
    }

    /** 全局按 UUID 文本排序再分批，避免 Java 有符号 UUID 比较与数据库行锁次序不同。 */
    @Override
    public List<UploadJob> lockByIds(UUID workspaceId, Set<UUID> jobIds) {
        var ordered =
                jobIds.stream().sorted(Comparator.comparing(UUID::toString)).toList();
        List<UploadJob> locked = new ArrayList<>(ordered.size());
        for (int start = 0; start < ordered.size(); start += LOCK_BATCH_SIZE) {
            var batch = ordered.subList(start, Math.min(start + LOCK_BATCH_SIZE, ordered.size()));
            mapper.lockJobs(workspaceId, batch).stream().map(this::toDomain).forEach(locked::add);
        }
        return locked;
    }

    /** 按筛选条件分页查询上传任务。 */
    @Override
    public List<UploadJob> list(UUID workspaceId, UploadJobFilter filter, long offset, int limit) {
        return mapper
                .listJobs(
                        workspaceId,
                        filter.createdBy(),
                        filter.status() == null ? null : filter.status().name(),
                        filter.batchId(),
                        filter.extension(),
                        filter.failureCode(),
                        filter.createdFrom(),
                        filter.createdTo(),
                        offset,
                        limit)
                .stream()
                .map(this::toDomain)
                .toList();
    }

    /** 查询重复候选文件已关联的资产摘要。 */
    @Override
    public List<DuplicateAsset> findLinkedAssets(UUID workspaceId, UUID fileObjectId, UUID actorId) {
        return mapper.findLinkedAssets(workspaceId, fileObjectId, actorId).stream()
                .map(row -> new DuplicateAsset(row.assetId, row.title, row.status))
                .toList();
    }

    /** 查询指定批次内的上传任务。 */
    @Override
    public List<UploadJob> listByBatch(UUID workspaceId, UUID batchId, UUID createdBy) {
        return mapper.listJobsByBatch(workspaceId, batchId, createdBy).stream()
                .map(this::toDomain)
                .toList();
    }

    /** 判断原上传任务是否已有待确认或已登记的重试任务。 */
    @Override
    public boolean hasActiveRetry(UUID workspaceId, UUID originalJobId) {
        return mapper.hasActiveRetry(workspaceId, originalJobId);
    }

    /** 分页查询工作空间内的上传批次。 */
    @Override
    public List<UploadBatch> listBatches(UUID workspaceId, UUID createdBy, long offset, int limit) {
        return mapper.listBatches(workspaceId, createdBy, offset, limit).stream()
                .map(row -> new UploadBatch(row.id, row.workspaceId, row.createdBy, row.createdAt))
                .toList();
    }

    /** 将领域任务转换为持久化行，空枚举值用空字符串表示未设置。 */
    private UploadJobRow toRow(UploadJob job) {
        UploadJobRow row = new UploadJobRow();
        row.id = job.id();
        row.workspaceId = job.workspaceId();
        row.batchId = job.batchId();
        row.status = job.status().name();
        row.originalName = job.originalName();
        row.sizeBytes = job.sizeBytes();
        row.declaredMimeType = job.declaredMimeType();
        row.detectedMimeType = job.detectedMimeType();
        row.mimeType = job.mimeType();
        row.sha256 = job.sha256();
        row.fileObjectId = job.fileObjectId();
        row.duplicateFileId = job.duplicateFileId();
        row.failureCode = job.failureCode();
        row.failureReason = job.failureReason();
        // 未设置确认动作时写入空字符串，避免违反非空约束
        row.confirmAction =
                job.confirmAction() == null ? "" : job.confirmAction().name();
        row.resultAssetId = job.resultAssetId();
        row.resultVersionId = job.resultVersionId();
        row.createdBy = job.createdBy();
        row.createdAt = job.createdAt();
        row.updatedAt = job.updatedAt();
        row.lockVersion = job.lockVersion();
        row.retryOfJobId = job.retryOfJobId();
        return row;
    }

    /** 将持久化行还原为领域任务。 */
    private UploadJob toDomain(UploadJobRow row) {
        return UploadJob.reconstitute(
                row.id,
                row.workspaceId,
                row.batchId,
                UploadJobStatus.valueOf(row.status),
                row.originalName,
                row.sizeBytes,
                row.declaredMimeType,
                row.detectedMimeType,
                row.mimeType,
                row.sha256,
                row.fileObjectId,
                row.duplicateFileId,
                row.failureCode,
                row.failureReason,
                // 空字符串还原为 null，避免枚举解析失败
                row.confirmAction == null || row.confirmAction.isBlank()
                        ? null
                        : ConfirmAction.valueOf(row.confirmAction),
                row.resultAssetId,
                row.resultVersionId,
                row.createdBy,
                row.createdAt,
                row.updatedAt,
                row.lockVersion,
                row.retryOfJobId);
    }
}
