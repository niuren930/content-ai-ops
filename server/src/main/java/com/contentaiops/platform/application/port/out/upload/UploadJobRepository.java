package com.contentaiops.platform.application.port.out.upload;

import com.contentaiops.platform.domain.upload.DuplicateAsset;
import com.contentaiops.platform.domain.upload.UploadBatch;
import com.contentaiops.platform.domain.upload.UploadJob;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** 上传批次与上传任务的持久化端口；查询始终限定工作空间。 */
public interface UploadJobRepository {
    /** 本人查询上传中任务时，获取已核对的分片字节数，非分片任务为空。 */
    Long receivedPartBytes(UUID workspaceId, UUID jobId);
    /** 读取新准备任务的原始声明大小；旧任务未记录时为空。 */
    Long declaredSize(UUID workspaceId, UUID jobId);

    /** 在准备事务内冻结声明大小，供同幂等键请求比对，不作为实际大小依据。 */
    void recordDeclaredSize(UUID workspaceId, UUID jobId, long declaredSize);

    /** 原子抢占唯一文件接收者，重试使用新任务身份。 */
    boolean claimTransfer(UUID workspaceId, UUID jobId);

    /** 读取任务阶段时间线，调用方先校验任务可见性。 */
    List<com.contentaiops.platform.domain.upload.UploadPhase> phases(UUID workspaceId, UUID jobId);

    /** 串行化批次追加、完成和整批取消。 */
    void lockBatch(UUID workspaceId, UUID batchId);
    /** 标记批次封闭，释放未合并分片并禁止新的上传与重试。 */
    void closeBatch(UUID workspaceId, UUID batchId);
    /** 读取批次是否已封闭。 */
    boolean batchClosed(UUID workspaceId, UUID batchId);
    /** 查找超时的未完成任务，后台用于收敛断网、崩溃遗留状态。 */
    List<UploadJob> expired(java.time.OffsetDateTime before);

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

    /** 在当前事务内按固定顺序锁定指定任务，缺失或其他空间的任务不返回。 */
    List<UploadJob> lockByIds(UUID workspaceId, Set<UUID> jobIds);

    /** 按工作空间与筛选条件分页查询上传任务，按创建时间倒序。 */
    List<UploadJob> list(UUID workspaceId, UploadJobFilter filter, long offset, int limit);

    /** 查询同空间重复候选文件已经关联的资产摘要。 */
    List<DuplicateAsset> findLinkedAssets(UUID workspaceId, UUID fileObjectId, UUID actorId);

    /** 查询指定批次内的上传任务，按创建时间升序；createdBy 非空时仅返回该用户上传的任务。 */
    List<UploadJob> listByBatch(UUID workspaceId, UUID batchId, UUID createdBy);

    /** 判断原上传任务是否已有进行中、待确认或已登记的重试任务，避免产生多条有效尝试。 */
    boolean hasActiveRetry(UUID workspaceId, UUID originalJobId);

    /** 按创建时间倒序分页查询上传批次；createdBy 非空时仅返回该用户创建的批次。 */
    List<UploadBatch> listBatches(UUID workspaceId, UUID createdBy, long offset, int limit);
}
