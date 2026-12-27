package com.contentaiops.platform.application.port.out.operations;

import com.contentaiops.platform.domain.operations.WorkspaceMetrics.*;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** 只读观测端口，所有查询强制指定单个空间。 */
public interface OperationsRepository {
    /** 汇总上传与指定时间窗口的审计。 */
    Activity activity(UUID workspaceId, OffsetDateTime since, OffsetDateTime now);
    /** 按实际调度租约统计队列，不修改任务。 */
    List<Queue> queues(UUID workspaceId, OffsetDateTime now, OffsetDateTime leaseBefore);
    /** 精确匹配请求或链路标识，不接受通配符。 */
    List<Task> tasks(UUID workspaceId, String correlation, int limit);
}
