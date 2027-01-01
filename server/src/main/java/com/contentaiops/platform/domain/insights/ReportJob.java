package com.contentaiops.platform.domain.insights;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 异步作业只返回进度与版本指针，不携带任何冻结数据。
 * @param id 作业或导出标识
 * @param workspaceId 所属空间
 * @param versionId 绑定的快照标识
 * @param kind 生成或导出格式
 * @param status 当前阶段
 * @param attempt 已领取次数，也用于阻止过期提交
 * @param createdAt 首次排队时刻
 * @param finishedAt 成功或失败时刻
 */
public record ReportJob(
        UUID id,
        UUID workspaceId,
        UUID versionId,
        Kind kind,
        Status status,
        int attempt,
        OffsetDateTime createdAt,
        OffsetDateTime finishedAt) {
    /** 生成与文件类型共享一个队列。 */
    public enum Kind {
        /** 生成可见版本。 */
        GENERATE,
        /** 独立网页。 */
        HTML,
        /** 纯文本排版。 */
        MARKDOWN,
        /** 明细表格。 */
        CSV
    }
    /** 只有失败作业可由用户重试。 */
    public enum Status {
        /** 已入队。 */
        QUEUED,
        /** 正在租约期内运行。 */
        RUNNING,
        /** 可交付。 */
        SUCCEEDED,
        /** 未能完成。 */
        FAILED
    }
    /** 反馈只针对本次分享，不进入资产使用统计。 */
    public enum Feedback {
        /** 收件人确认有用。 */
        HELPFUL,
        /** 需核查统计范围。 */
        CHECK_SCOPE,
        /** 需核查数据。 */
        CHECK_DATA,
        /** 创建者已处理。 */
        RESOLVED;
        /** 收件人提出问题，创建者只能处理已有问题。 */
        public boolean accepts(boolean owner, Feedback previous) {
            return owner ? this == RESOLVED && (previous == CHECK_SCOPE || previous == CHECK_DATA) : this != RESOLVED;
        }
    }
    /** 避免重试改变输入或覆盖成功版本。 */
    public boolean retryable() {
        return status == Status.FAILED;
    }
}
