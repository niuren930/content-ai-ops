package com.contentaiops.platform.application.port.out.importing;

import com.contentaiops.platform.domain.importing.ImportJob;
import com.contentaiops.platform.domain.importing.ImportJobStatus;
import com.contentaiops.platform.domain.importing.ImportRow;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** CSV 批量导入任务与导入行的持久化端口；所有读写都限定工作空间。 */
public interface ImportJobRepository {
    /** 创建导入任务。 */
    ImportJob create(ImportJob job);

    /** 批量写入导入预览行。 */
    void createRows(List<ImportRow> rows);

    /** 按工作空间与导入任务 ID 查询。 */
    Optional<ImportJob> findById(UUID workspaceId, UUID importJobId);

    /** 按工作空间与导入任务 ID 查询并锁定任务行，用于串行化确认。 */
    Optional<ImportJob> lockById(UUID workspaceId, UUID importJobId);

    /** 按创建人、批次与状态分页查询导入任务，按创建时间倒序。 */
    List<ImportJob> list(
            UUID workspaceId, UUID createdBy, UUID batchId, ImportJobStatus status, long offset, int limit);

    /** 按原始行号顺序查询导入任务的逐行记录。 */
    List<ImportRow> findRows(UUID workspaceId, UUID importJobId);

    /** 使用乐观锁更新导入任务状态与汇总。 */
    void update(ImportJob job);

    /** 更新已确认行的选择与结果字段。 */
    void updateRows(List<ImportRow> rows);
}
