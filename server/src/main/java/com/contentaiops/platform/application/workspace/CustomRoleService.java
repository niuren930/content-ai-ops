package com.contentaiops.platform.application.workspace;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.workspace.CustomRole;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 管理操作沿用成员配置锁，更新与成员分配串行并写入审计。 */
@Service
public class CustomRoleService {
    /** 角色定义和成员共享的空间仓储。 */
    private final WorkspaceRepository repository;
    /** 会话及管理员权限校验。 */
    private final WorkspaceAccessService access;
    /** 角色变更审计。 */
    private final AuditService audit;
    /** 邀请授权变更判定使用应用统一时钟。 */
    private final Clock clock;

    /** 注入管理端口和时钟。 */
    public CustomRoleService(
            WorkspaceRepository repository, WorkspaceAccessService access, AuditService audit, Clock clock) {
        this.repository = repository;
        this.access = access;
        this.audit = audit;
        this.clock = clock;
    }

    /** 普通成员仅从自身成员响应获取权限，不能列出管理目录。 */
    @Transactional(readOnly = true)
    public List<CustomRole> list(UUID ws, UUID actor, RequestMetadata request) {
        access.require(ws, actor, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, request);
        return repository.customRoles(ws);
    }

    /** 先做授权，再锁定空间并复查，不能用过期的管理员身份写入。 */
    private List<CustomRole> lock(UUID ws, UUID actor, RequestMetadata request) {
        access.require(ws, actor, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, request);
        repository.lockMembershipChanges(ws);
        return list(ws, actor, request);
    }

    /** 校验目标属于当前空间且版本匹配。 */
    private void check(List<CustomRole> catalog, UUID id, Long version) {
        var current = catalog.stream()
                .filter(role -> role.id().equals(id))
                .findFirst()
                .orElseThrow(() -> new ApplicationExceptions.NotFound("角色不存在"));
        if (version == null) throw new ApplicationExceptions.BadRequest("请提供角色版本");
        if (current.lockVersion() != version) throw new ApplicationExceptions.Conflict("角色已被修改，请刷新后重试");
    }

    /** 创建或修改自定义角色，不能覆盖系统角色。 */
    @Transactional
    public CustomRole save(
            UUID ws,
            UUID id,
            String name,
            String description,
            CustomRole.Scope scope,
            Set<WorkspacePermission> grants,
            boolean enabled,
            Long version,
            UUID actor,
            RequestMetadata request) {
        var catalog = lock(ws, actor, request);
        if (id != null) check(catalog, id, version);
        else if (version != null) throw new ApplicationExceptions.BadRequest("创建角色时不要指定版本");
        CustomRole role;
        try {
            role = new CustomRole(
                    ws,
                    id == null ? UUID.randomUUID() : id,
                    name,
                    description,
                    scope,
                    grants,
                    enabled,
                    version == null ? 0 : version + 1,
                    OffsetDateTime.now(clock));
        } catch (IllegalArgumentException e) {
            throw new ApplicationExceptions.BadRequest(e.getMessage());
        }
        repository.saveRole(role, version);
        audit.recordSuccess(
                AuditContext.actor(ws, actor, request),
                id == null ? AuditAction.ROLE_CREATE : AuditAction.ROLE_UPDATE,
                "CustomRole",
                role.id());
        return role;
    }

    /** 仅可移除没有成员和邀请引用的角色。 */
    @Transactional
    public void delete(UUID ws, UUID id, long version, UUID actor, RequestMetadata request) {
        check(lock(ws, actor, request), id, version);
        repository.deleteRole(ws, id, version);
        audit.recordSuccess(AuditContext.actor(ws, actor, request), AuditAction.ROLE_DELETE, "CustomRole", id);
    }
}
