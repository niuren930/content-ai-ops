package com.contentaiops.platform.application.inbox;

import static com.contentaiops.platform.domain.workspace.WorkspacePermission.*;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.pagination.*;
import com.contentaiops.platform.application.port.out.inbox.InboxRepository;
import com.contentaiops.platform.application.port.out.workorder.WorkOrderRepository;
import com.contentaiops.platform.application.workspace.ContentScope;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.inbox.InboxNotice;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

/** 站内提醒只从当前用户可见的业务状态产生，权限和标记使用同一个事务快照。 */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class InboxService {
    /** 成员身份及显式拒绝。 */
    private final WorkspaceAccessService access;
    /** 跨模块只读投影及个人回执。 */
    private final InboxRepository inbox;
    /** 已读操作审计。 */
    private final AuditService audit;
    /** 使用业务时钟，不接受客户端时间。 */
    private final Clock clock;
    /** 注入已授权查询的依赖。 */
    public InboxService(WorkspaceAccessService access, InboxRepository inbox, AuditService audit, Clock clock) {
        this.access = access;
        this.inbox = inbox;
        this.audit = audit;
        this.clock = clock;
    }
    /** 有效权限已经扣除关闭模块和明确禁止项，动作和读取范围分别判断。 */
    private InboxRepository.Scope scope(UUID ws, UUID actor, RequestMetadata request) {
        var member = access.requireMembership(ws, actor, request).membership();
        var now = OffsetDateTime.now(clock);
        return new InboxRepository.Scope(
                ws,
                actor,
                member.allows(WORK_ORDER_READ) ? ContentScope.workOrderScope(member) : "",
                WorkOrderRepository.Priority.forMember(member),
                member.allows(ASSET_READ),
                member.broadRead(ASSET_READ),
                member.allows(ASSET_REVIEW),
                member.allows(ASSET_WRITE),
                member.broadWrite(ASSET_WRITE),
                member.allows(ASSET_PUBLISH),
                member.allows(RELEASE_READ) && member.allows(RELEASE_CONTROL),
                member.allows(CLAIM_READ),
                member.allows(CLAIM_USE),
                member.allows(FEEDBACK_READ),
                member.broadRead(FEEDBACK_READ),
                member.allows(FEEDBACK_MANAGE),
                now,
                now.plusHours(InboxNotice.SOON_HOURS),
                now.plusDays(InboxNotice.EXPIRY_DAYS));
    }
    /** 仅返回当前工作空间内本人未读总数。 */
    public long unread(UUID ws, UUID actor, RequestMetadata request) {
        return inbox.unread(scope(ws, actor, request));
    }
    /** 按当前授权分页，已完成事项自动退出待办。 */
    public PageResult<InboxNotice> list(
            UUID ws, UUID actor, InboxRepository.Filter filter, PageRequest page, RequestMetadata request) {
        return PageResult.fromFetched(
                inbox.list(scope(ws, actor, request), filter, page.offset(), page.fetchSize()), page);
    }
    /** 已失效、已读或其他成员的键均不产生新回执，不返回其是否曾经存在。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void markRead(UUID ws, UUID actor, List<String> keys, RequestMetadata request) {
        if (inbox.markRead(scope(ws, actor, request), keys) > 0)
            audit.recordSuccess(AuditContext.actor(ws, actor, request), AuditAction.INBOX_READ, "Membership", actor);
    }
}
