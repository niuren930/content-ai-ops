package com.contentaiops.platform.domain.operations;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** 空间管理员的只读观测快照，容量与队列均按本空间统计。 */
public record WorkspaceMetrics(
        /** 同一事务的观测时刻。 */
        OffsetDateTime observedAt,
        /** 生效配额，字节。 */
        long quotaBytes,
        /** 计入配额的去重文件，字节。 */
        long usedBytes,
        /** 空间上传任务与审计计数。 */
        Activity activity,
        /** 每种队列固定一行，空队列返回零。 */
        List<Queue> queues,
        /** 最近的任务元数据，不含载荷和异常正文。 */
        List<Task> tasks,
        /** 任务明细是否还有更早的匹配项。 */
        boolean truncated) {
    /** 审计采用过去二十四小时窗口，上传按保留的任务记录统计。 */
    public record Activity(
            /** 待传输或预检中的上传数。 */
            long uploading,
            /** 上传失败数，保留重试前历史。 */
            long uploadFailed,
            /** 文件隔离数。 */
            long quarantined,
            /** 通过原上传标识关联的重试次数。 */
            long uploadRetries,
            /** 最近二十四小时成功审计数。 */
            long auditSuccess,
            /** 最近二十四小时拒绝审计数。 */
            long auditDenied,
            /** 最近一次获得明确扫描结论的时间，含检测出风险，历史未知时为空。 */
            OffsetDateTime lastScanAt) {}

    /** 队列状态互斥，重试等待和租约过期分别是待执行和执行中的子集。 */
    public record Queue(
            /** 中继或安全扫描。 */
            String kind,
            /** 未领取总数，包含退避。 */
            long pending,
            /** 已领取且未结束数。 */
            long processing,
            /** 终态失败数。 */
            long failed,
            /** 已中继或扫描完成数。 */
            long completed,
            /** 等待再次领取数。 */
            long retrying,
            /** 已发生的额外领取次数。 */
            long retries,
            /** 当前超过租约的执行数。 */
            long expired,
            /** 最久已到期但未领取的秒数，未到期为零。 */
            long oldestReadySeconds) {}

    /** 每条任务仅投影排查所需的标识和状态，历史缺少追踪值时不伪造关联。 */
    public record Task(
            /** 队列种类。 */
            String kind,
            /** 事件或任务标识。 */
            UUID id,
            /** 数据库当前状态。 */
            String status,
            /** 已领取次数，含首次。 */
            int attempts,
            /** 创建时间，带时区。 */
            OffsetDateTime createdAt,
            /** 待领取任务最早可执行时间。 */
            OffsetDateTime availableAt,
            /** 原始请求标识。 */
            String requestId,
            /** 原始链路标识。 */
            String traceId) {}
}
