package com.contentaiops.platform.application.port.out.upload;

import com.contentaiops.platform.domain.upload.DuplicateAsset;
import com.contentaiops.platform.domain.upload.UploadBatch;
import com.contentaiops.platform.domain.upload.UploadJob;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 上传批次与上传任务的持久化端口；查询始终限定工作空间。 */
public interface UploadJobRepository {
    /** 创建上传批次。 */
    UploadBatch createBatch(UploadBatch batch);

    /** 按工作空间与批次 ID 查找上传批次。 */
    Optional<UploadBatch> findBatch(UUID workspaceId, UUID batchId);

    /** 创建上传任务。 */
    UploadJob create(UploadJob job);

    /** 使用乐观锁更新上传任务状态与结果字段。 */
    void update(UploadJob job);

    /** 按工作空间与任务 ID 查询。 */
    Optional<UploadJob> findById(UUID workspaceId, UUID jobId);

    /** 按工作空间与任务 ID 查询并锁定任务行，用于串行化确认和取消。 */
    Optional<UploadJob> lockById(UUID workspaceId, UUID jobId);

    /** 按工作空间与筛选条件分页查询上传任务，按创建时间倒序。 */
    List<UploadJob> list(UUID workspaceId, UploadJobFilter filter, long offset, int limit);

    /** 查询同空间重复候选文件已经关联的资产摘要。 */
    List<DuplicateAsset> findLinkedAssets(UUID workspaceId, UUID fileObjectId);

    /** 查询指定批次内的上传任务，按创建时间升序；createdBy 非空时仅返回该用户上传的任务。 */
    List<UploadJob> listByBatch(UUID workspaceId, UUID batchId, UUID createdBy);

    /** 判断原上传任务是否已有待确认或已登记的重试任务，避免重复重试产生多条有效任务。 */
    boolean hasActiveRetry(UUID workspaceId, UUID originalJobId);

    /** 按创建时间倒序分页查询上传批次；createdBy 非空时仅返回该用户创建的批次。 */
    List<UploadBatch> listBatches(UUID workspaceId, UUID createdBy, long offset, int limit);
}
