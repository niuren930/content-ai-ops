package com.contentaiops.platform.application.workspace;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.pagination.PageResult;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import com.contentaiops.platform.domain.workspace.WorkspaceUnit;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 单位与成员管理共用空间锁，不改变成员角色、受众或文件访问能力。 */
@Service
public class WorkspaceUnitService {
    /** 组织与成员在同一工作空间内保存。 */
    private final WorkspaceRepository repository;
    /** 每次读取和写入均须管理员资格。 */
    private final WorkspaceAccessService access;
    /** 成功记录与变更同事务提交。 */
    private final AuditService audit;

    /** 注入工作空间端口、鉴权和审计服务。 */
    public WorkspaceUnitService(WorkspaceRepository repository, WorkspaceAccessService access, AuditService audit) {
        this.repository = repository;
        this.access = access;
        this.audit = audit;
    }
    /** 只允许成员管理员查阅目录。 */
    @Transactional(readOnly = true)
    public PageResult<WorkspaceUnit> list(UUID ws, PageRequest page, UUID actor, RequestMetadata request) {
        access.require(ws, actor, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, request);
        return PageResult.fromFetched(repository.units(ws, page.offset(), page.fetchSize()), page);
    }
    /** 等锁期间可能已被撤权，锁内重新读取。 */
    private void lock(UUID ws, UUID actor, RequestMetadata request) {
        access.require(ws, actor, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, request);
        repository.lockMembershipChanges(ws);
        access.require(ws, actor, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, request);
    }
    /** 改名或停用发生于选择之后时，阻止按旧名称分配。 */
    private WorkspaceUnit current(UUID ws, UUID id, long version) {
        var unit = repository.unit(ws, id).orElseThrow(() -> new ApplicationExceptions.NotFound("单位不存在"));
        if (unit.lockVersion() != version) throw new ApplicationExceptions.Conflict("单位已修改，请刷新后重试");
        return unit;
    }
    /** 创建默认启用的空单位。 */
    @Transactional
    public WorkspaceUnit create(UUID ws, String name, UUID actor, RequestMetadata request) {
        lock(ws, actor, request);
        return save(new WorkspaceUnit(ws, UUID.randomUUID(), name, true, 0), actor, request);
    }
    /** 仅修改名称和状态，历史进度保持不变。 */
    @Transactional
    public WorkspaceUnit update(
            UUID ws, UUID id, String name, boolean enabled, long version, UUID actor, RequestMetadata request) {
        lock(ws, actor, request);
        var existing = current(ws, id, version);
        WorkspaceUnit revised;
        try {
            revised = existing.revise(name, enabled, !enabled && repository.hasUnitMembers(ws, id));
        } catch (IllegalStateException conflict) {
            throw new ApplicationExceptions.Conflict(conflict.getMessage());
        }
        return save(revised, actor, request);
    }
    /** 只记录稳定标识，避免在审计摘要中泄露单位名称。 */
    private WorkspaceUnit save(WorkspaceUnit unit, UUID actor, RequestMetadata request) {
        repository.saveUnit(unit);
        audit.recordSuccess(
                AuditContext.actor(unit.workspaceId(), actor, request),
                AuditAction.UNIT_SAVE,
                "WorkspaceUnit",
                unit.id());
        return unit;
    }
    /**
     * 选择时的成员快照，禁止按数据库最新版本静默覆盖。
     * @param userId 本空间账号标识
     * @param lockVersion 成员配置版本
     */
    public record Selection(UUID userId, long lockVersion) {}

    /** 先校验全部选择，再逐人更新与审计。任意失败均回滚。 */
    @Transactional
    public void change(
            UUID ws,
            UUID id,
            long version,
            boolean assign,
            List<Selection> members,
            UUID actor,
            RequestMetadata request) {
        lock(ws, actor, request);
        var unit = current(ws, id, version);
        var seen = new HashSet<UUID>();
        for (var choice : members) {
            if (!seen.add(choice.userId())) throw new ApplicationExceptions.BadRequest("请勿重复选择成员");
            var member = repository
                    .findMembership(ws, choice.userId())
                    .orElseThrow(() -> new ApplicationExceptions.NotFound("成员不存在"));
            if (member.lockVersion() != choice.lockVersion()) throw new ApplicationExceptions.Conflict("成员已修改，请刷新后重试");
            try {
                unit.checkChange(member, assign);
            } catch (IllegalStateException conflict) {
                throw new ApplicationExceptions.Conflict(conflict.getMessage());
            }
        }
        for (var choice : members) {
            repository.changeUnit(ws, id, choice.userId(), choice.lockVersion(), assign);
            audit.recordSuccess(
                    AuditContext.actor(ws, actor, request),
                    assign ? AuditAction.UNIT_ASSIGN : AuditAction.UNIT_REMOVE,
                    "Membership",
                    choice.userId());
        }
    }
}
