package com.contentaiops.platform.application.workorder;

import com.contentaiops.platform.application.audit.*;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.pagination.*;
import com.contentaiops.platform.application.port.out.workorder.ProductionFacts;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workspace.*;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.insights.*;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

/** 截止队列与首审队列独立统计，与看板按相同身份裁剪。 */
@Service
public class ProductionService {
    /** 制作单读取资格。 */
    private final WorkspaceAccessService access;
    /** 读取空间时区和当前页制作人名称。 */
    private final WorkspaceRepository spaces;
    /** 服务端聚合和分页证据。 */
    private final ProductionFacts facts;
    /** 只记录本次查询，不复制内容。 */
    private final AuditService audit;
    /** 统一统计时刻。 */
    private final Clock clock;
    /** 授权和时钟不能由用户传入。 */
    public ProductionService(
            WorkspaceAccessService access,
            WorkspaceRepository spaces,
            ProductionFacts facts,
            AuditService audit,
            Clock clock) {
        this.access = access;
        this.spaces = spaces;
        this.facts = facts;
        this.audit = audit;
        this.clock = clock;
    }
    /** 同次查询范围内的汇总、口径和明细。
     * @param workspaceId 已授权的当前空间
     * @param window 按工作空间时区的观察窗口
     * @param restricted 是否只看受派或有发布资格的单据
     * @param typeCode 可选资料类型
     * @param focus 本页的证据筛选
     * @param delivery 按期合格交付率
     * @param firstPass 首次审核通过率
     * @param rework 平均每单退回次数
     * @param late 迟交且已通过单数
     * @param overdue 已到期尚无合格稿的单数
     * @param upcoming 未到期且暂无合格稿的单数
     * @param inProgress 首审队列中仍在制单数
     * @param byType 类型汇总，按退回次数降序
     * @param evidence 当前筛选条件下的明细页
     * @param assignees 仅当页任务所涉及的制作人名称
     */
    public record Report(
            UUID workspaceId,
            MetricPeriod.Window window,
            boolean restricted,
            String typeCode,
            ProductionFacts.Focus focus,
            Metric delivery,
            Metric firstPass,
            Metric rework,
            long late,
            long overdue,
            long upcoming,
            long inProgress,
            List<ProductionFacts.Totals> byType,
            PageResult<ProductionFacts.Evidence> evidence,
            Map<UUID, String> assignees) {}
    /** 汇总和明细同一快照；只对原始整数求和，禁止平均类型百分比。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Report report(
            UUID workspaceId,
            MetricPeriod period,
            ProductionFacts.Focus focus,
            String typeCode,
            PageRequest page,
            UUID actor,
            RequestMetadata request) {
        return report(workspaceId, period, focus, typeCode, page, actor, request, null);
    }
    /** 报告额外允许按当前组织归属筛选，目录与成员归属均仅对成员管理员可见。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Report report(
            UUID workspaceId,
            MetricPeriod period,
            ProductionFacts.Focus focus,
            String typeCode,
            PageRequest page,
            UUID actor,
            RequestMetadata request,
            UUID unitId) {
        if (unitId != null) access.require(workspaceId, actor, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, request);
        var member = access.require(workspaceId, actor, WorkspacePermission.WORK_ORDER_READ, request)
                .membership();
        if (typeCode != null && !typeCode.matches("[a-zA-Z0-9._-]{1,64}"))
            throw new ApplicationExceptions.BadRequest("资料类型编码无效");
        var zone = spaces.findById(workspaceId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound("工作空间不存在"))
                .timezone();
        var window = period.at(OffsetDateTime.now(clock), zone);
        var scope = new ProductionFacts.Scope(
                workspaceId, actor, ContentScope.workOrderScope(member), window, unitId, typeCode);
        var groups = facts.totals(scope);
        long due = 0, onTime = 0, late = 0, overdue = 0, reviewed = 0, passed = 0, returns = 0, inProgress = 0;
        for (var row : groups) {
            due += row.due();
            onTime += row.onTime();
            late += row.late();
            overdue += row.overdue();
            reviewed += row.reviewed();
            passed += row.firstPassed();
            returns += row.returns();
            inProgress += row.inProgress();
        }
        var evidence = PageResult.fromFetched(facts.evidence(scope, focus, page.offset(), page.fetchSize()), page);
        var ids = evidence.items().stream()
                .map(ProductionFacts.Evidence::assigneeId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        var names = spaces.findUserDisplayNames(workspaceId, ids);
        audit.recordReadSuccess(
                AuditContext.actor(workspaceId, actor, request),
                AuditAction.PRODUCTION_REPORT,
                "Workspace",
                workspaceId);
        return new Report(
                workspaceId,
                window,
                !member.allOrders(),
                typeCode,
                focus,
                Metric.percent("core.delivery_ontime", onTime, due),
                Metric.percent("core.first_pass", passed, reviewed),
                Metric.mean("core.rework_mean", returns, reviewed),
                late,
                overdue,
                due - onTime - late - overdue,
                inProgress,
                groups,
                evidence,
                names);
    }
}
