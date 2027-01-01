package com.contentaiops.platform.application.port.out.inbox;

import com.contentaiops.platform.application.port.out.workorder.WorkOrderRepository;
import com.contentaiops.platform.domain.inbox.InboxNotice;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** 消息中心的查询和已读端口，所有入口复用当前成员的授权范围。 */
public interface InboxRepository {
    /** 仅由已授权的应用服务构造，不能接受客户端指定的操作人和权限。
     * @param workspaceId 业务空间
     * @param actorId 当前成员
     * @param readScope 制作单可见范围，空值表示无权读取
     * @param priority 制作单可推进动作
     * @param versions 允许读取资产版本
     * @param broadVersions 允许查看全空间版本
     * @param review 允许审核受派版本
     * @param write 允许修订本人制作的版本
     * @param broadWrite 允许跨归属写入资产
     * @param publish 允许核验许可和入库
     * @param releases 允许查阅及控制发放
     * @param claims 允许查阅本人领取记录
     * @param use 允许实际领取和确认使用
     * @param feedback 允许查看反馈
     * @param broadFeedback 允许查看其他人的反馈
     * @param manageFeedback 允许跟进反馈
     * @param now 本次业务判断时刻
     * @param soon 临期上界，包含边界
     * @param expiry 许可提醒上界，包含边界
     */
    record Scope(
            UUID workspaceId,
            UUID actorId,
            String readScope,
            WorkOrderRepository.Priority priority,
            boolean versions,
            boolean broadVersions,
            boolean review,
            boolean write,
            boolean broadWrite,
            boolean publish,
            boolean releases,
            boolean claims,
            boolean use,
            boolean feedback,
            boolean broadFeedback,
            boolean manageFeedback,
            OffsetDateTime now,
            OffsetDateTime soon,
            OffsetDateTime expiry) {}
    /** 过滤条件只收窄授权范围。 */
    enum Filter {
        /** 全部当前提醒。 */
        ALL,
        /** 尚未标为已读。 */
        UNREAD,
        /** 临期、逾期或撤回。 */
        URGENT,
        /** 七天内到期的当前正式版，不含已到期记录。 */
        EXPIRING,
        /** 未来四十八小时内到期，沿用提醒临期阶段。 */
        EXPIRING_SOON,
        /** 已过批准使用期限的当前正式版。 */
        EXPIRED
    }
    /** 按紧急程度和截止时间分页，先校验阅读资格。 */
    List<InboxNotice> list(Scope scope, Filter filter, long offset, int limit);
    /** 顶栏只需要未读数，不预载标题。 */
    long unread(Scope scope);
    /** 只对仍可见的指定提醒写入回执，重复读取保持首次时刻。 */
    int markRead(Scope scope, List<String> keys);
}
