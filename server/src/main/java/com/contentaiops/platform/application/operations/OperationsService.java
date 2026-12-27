package com.contentaiops.platform.application.operations;

import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.file.WorkspaceUploadPolicyService;
import com.contentaiops.platform.application.port.out.file.ContentFileRepository;
import com.contentaiops.platform.application.port.out.operations.OperationsRepository;
import com.contentaiops.platform.application.processing.ProcessingPolicy;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.domain.operations.WorkspaceMetrics;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 按当前空间审计权限提供同一快照的运维信息，观测不产生额外成功审计。 */
@Service
public class OperationsService {
    /** 明细只用于快速排查，超限时提示按标识筛选。 */
    private static final int TASK_LIMIT = 20;
    /** 鉴权沿用成员显式拒绝。 */
    private final WorkspaceAccessService access;
    /** 空间任务统计。 */
    private final OperationsRepository operations;
    /** 复用上传时的容量口径。 */
    private final ContentFileRepository files;
    /** 有效配额同时受部署上限约束。 */
    private final WorkspaceUploadPolicyService policies;
    /** 与调度器一致的租约。 */
    private final ProcessingPolicy processing;
    /** 固定各统计项的时刻。 */
    private final Clock clock;

    /** 注入授权、容量、任务及时间依赖。 */
    public OperationsService(
            WorkspaceAccessService access,
            OperationsRepository operations,
            ContentFileRepository files,
            WorkspaceUploadPolicyService policies,
            ProcessingPolicy processing,
            Clock clock) {
        this.access = access;
        this.operations = operations;
        this.files = files;
        this.policies = policies;
        this.processing = processing;
        this.clock = clock;
    }

    /** 追踪过滤只作用于明细，无权查询由鉴权服务独立记拒绝审计。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public WorkspaceMetrics snapshot(UUID workspaceId, UUID actorId, String correlation, RequestMetadata metadata) {
        access.require(workspaceId, actorId, WorkspacePermission.WORKSPACE_VIEW_AUDIT, metadata);
        var now = OffsetDateTime.now(clock);
        var tasks = operations.tasks(workspaceId, correlation, TASK_LIMIT + 1);
        return new WorkspaceMetrics(
                now,
                policies.effective(workspaceId).workspaceQuotaBytes(),
                files.sumStoredBytes(workspaceId),
                operations.activity(workspaceId, now.minusHours(24), now),
                operations.queues(workspaceId, now, now.minus(processing.taskLease())),
                List.copyOf(tasks.subList(0, Math.min(TASK_LIMIT, tasks.size()))),
                tasks.size() > TASK_LIMIT);
    }
}
