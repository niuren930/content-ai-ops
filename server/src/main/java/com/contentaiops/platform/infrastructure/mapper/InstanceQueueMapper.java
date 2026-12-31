package com.contentaiops.platform.infrastructure.mapper;

import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 仅供实例日志采集。只读活动队列的数值汇总，禁止将全实例数据返回空间接口。 */
@Mapper
public interface InstanceQueueMapper {
    /** 两类固定队列的可领取量、最老等待秒数以及超时未释放的租约数。 */
    record Sample(
            /** 队列类型，固定为 OUTBOX 或 SCAN。 */
            String kind,
            /** 已结束退避且未耗尽尝试的待领取数。 */
            long ready,
            /** 最早已到期任务的等待秒数，空队列为零。 */
            long oldestSeconds,
            /** 已超出租约的处理中任务数，包括等待收敛的终态。 */
            long expired) {}

    /** 复用领取条件及应用时钟，按状态和可用时间限定扫描范围，避免读取已完成的历史正文。 */
    // 同一事务中也可能有其他适配器刚更新租约，采样必须重新读取数据库。
    @Options(timeout = 3, useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select(
            """
        SELECT 'OUTBOX' AS kind, count(*) FILTER (WHERE status='PENDING') AS ready,
          COALESCE(floor(extract(epoch FROM (CAST(#{now} AS timestamptz) -
            min(available_at) FILTER (WHERE status='PENDING')))),0)::bigint AS oldest_seconds,
          count(*) FILTER (WHERE status='PROCESSING') AS expired
        FROM outbox_event
        WHERE (status='PENDING' AND available_at<=#{now} AND attempts<#{attempts})
           OR (status='PROCESSING' AND locked_at<#{leaseBefore})
        UNION ALL
        SELECT 'SCAN', count(*) FILTER (WHERE status='PENDING'),
          COALESCE(floor(extract(epoch FROM (CAST(#{now} AS timestamptz) -
            min(available_at) FILTER (WHERE status='PENDING')))),0)::bigint,
          count(*) FILTER (WHERE status='PROCESSING')
        FROM file_processing_task
        WHERE (status='PENDING' AND available_at<=#{now} AND attempts<max_attempts)
           OR (status='PROCESSING' AND started_at<#{leaseBefore})
        """)
    List<Sample> sample(
            @Param("now") OffsetDateTime now,
            @Param("leaseBefore") OffsetDateTime leaseBefore,
            @Param("attempts") int attempts);
}
