package com.contentaiops.platform.domain.inbox;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * 从业务当前状态投影的站内提醒，不授予访问权或代替确认使用。
 * @param key 本人已读回执对应的状态键
 * @param kind 待处理动作或状态变化
 * @param targetId 要打开的制作单、资产、清单、领取记录或反馈标识
 * @param detailId 版本或待领清单项标识，其他类型为空
 * @param title 当前可见的业务标题，反馈仅显示场景
 * @param dueAt 截止或失效时刻，可为空
 * @param urgency 由当前时间和截止时间决定的提醒阶段
 * @param read 已读仅表示本人知晓
 */
public record InboxNotice(
        String key,
        Kind kind,
        UUID targetId,
        UUID detailId,
        String title,
        OffsetDateTime dueAt,
        Urgency urgency,
        boolean read) {
    /** 和任务看板一致，以绝对小时数判断临期。 */
    public static final int SOON_HOURS = 48;
    /** 当前正式版提前一周提醒维护使用范围。 */
    public static final int EXPIRY_DAYS = 7;
    /** 提醒阶段独立记已读，防止提前阅读压掉临期提醒。 */
    public enum Urgency {
        /** 普通待办。 */
        NORMAL,
        /** 未来 48 小时内到期。 */
        SOON,
        /** 交付已逾期，或使用范围已失效。 */
        LATE,
        /** 已领取内容撤回或外部副本待处置。 */
        WITHDRAWN
    }
    /** 动作码保持跨语言稳定，界面负责翻译。 */
    public enum Kind {
        /** 分派制作人。 */
        ORDER_ASSIGN,
        /** 本人接受制作单。 */
        ORDER_ACCEPT,
        /** 本人制作并提交。 */
        ORDER_DELIVER,
        /** 按审核意见返工。 */
        ORDER_REVISE,
        /** 审核本人受派制作单。 */
        ORDER_REVIEW,
        /** 制作单成品入库。 */
        ORDER_PUBLISH,
        /** 审核本人受派的资产版本。 */
        VERSION_REVIEW,
        /** 修订本人退回的稿件。 */
        VERSION_REVISE,
        /** 核验已通过审核的版本许可。 */
        VERSION_LICENSE,
        /** 已核验版本等待入库。 */
        VERSION_PUBLISH,
        /** 当前正式版的批准使用范围或许可到期。 */
        VERSION_EXPIRY,
        /** 草稿等待锁定。 */
        RELEASE_LOCK,
        /** 已锁定清单等待核验和开放。 */
        RELEASE_OPEN,
        /** 清单撤回后仍有待处置的外部副本。 */
        RELEASE_DISPOSE,
        /** 本人还有内容项待领取。 */
        CLAIM_COLLECT,
        /** 本人已领取的内容待确认。 */
        CLAIM_CONFIRM,
        /** 本人已领取的内容失效。 */
        CLAIM_WITHDRAWN,
        /** 处理可见的未结束反馈。 */
        FEEDBACK_HANDLE,
        /** 本人反馈已有最终结果。 */
        FEEDBACK_RESULT
    }
}
