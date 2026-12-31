package com.contentaiops.platform.application.workspace;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.pagination.PageResult;
import com.contentaiops.platform.application.port.out.audit.AuditEventRepository;
import com.contentaiops.platform.application.port.out.identity.UserAccountRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.audit.AuditEvent;
import com.contentaiops.platform.domain.identity.UserAccount;
import com.contentaiops.platform.domain.workspace.AudienceAction;
import com.contentaiops.platform.domain.workspace.MembershipStatus;
import com.contentaiops.platform.domain.workspace.Workspace;
import com.contentaiops.platform.domain.workspace.WorkspaceFeature;
import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspaceMode;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 编排工作空间用例，集中管理事务、权限和审计边界。 */
@Service
public class WorkspaceApplicationService {
    private final WorkspaceRepository workspaces;
    private final WorkspaceAccessService access;
    private final UserAccountRepository users;
    private final AuditService audit;
    private final AuditEventRepository auditEvents;

    /** 创建工作空间应用服务并注入仓储、权限和审计依赖。 */
    public WorkspaceApplicationService(
            WorkspaceRepository workspaces,
            WorkspaceAccessService access,
            UserAccountRepository users,
            AuditService audit,
            AuditEventRepository auditEvents) {
        this.workspaces = workspaces;
        this.access = access;
        this.users = users;
        this.audit = audit;
        this.auditEvents = auditEvents;
    }

    /** 列出当前用户参与的全部工作空间。 */
    @Transactional(readOnly = true)
    public PageResult<Workspace> list(UUID userId, PageRequest page, RequestMetadata request) {
        audit.recordReadSuccess(
                AuditContext.actor(null, userId, request), AuditAction.WORKSPACE_LIST, "Workspace", null);
        return PageResult.fromFetched(workspaces.findForUser(userId, page.offset(), page.fetchSize()), page);
    }

    /** 创建工作空间，并把创建者登记为 OWNER。 */
    @Transactional
    public Workspace create(String name, String timezone, UUID actorId, RequestMetadata request) {
        return create(name, timezone, actorId, request, WorkspaceMode.ENTERPRISE, false);
    }

    /** 按预设初始化工作空间，创建人须主动选择是否兼任制作人。 */
    @Transactional
    public Workspace create(
            String name,
            String timezone,
            UUID actorId,
            RequestMetadata request,
            WorkspaceMode mode,
            boolean joinAsProducer) {
        return createConfigured(name, timezone, actorId, request, mode, joinAsProducer, mode.defaults(), null);
    }

    /** 创建前统一校验模块依赖和时区，调用方已经核验模板来源。 */
    @Transactional
    public Workspace createConfigured(
            String name,
            String timezone,
            UUID actorId,
            RequestMetadata request,
            WorkspaceMode mode,
            boolean joinAsProducer,
            Set<WorkspaceFeature> features,
            String templateCode) {
        if (features.stream().anyMatch(java.util.Objects::isNull)) throw new ApplicationExceptions.BadRequest("无效的功能");
        if (!WorkspaceFeature.valid(features)) throw new ApplicationExceptions.BadRequest("制作与审核、发布与领取需先启用计划与缺口");
        // 校验时区是否为有效 IANA 时区，非法时返回 400
        try {
            java.time.ZoneId.of(timezone.trim());
        } catch (java.time.DateTimeException exception) {
            throw new ApplicationExceptions.BadRequest("工作空间时区必须是有效的 IANA 时区");
        }
        // 创建空间的同时由仓储建立创建者的 OWNER 成员关系
        Workspace workspace =
                workspaces.create(name.trim(), timezone.trim(), actorId, mode, joinAsProducer, features, templateCode);
        audit.recordSuccess(
                AuditContext.actor(workspace.id(), actorId, request),
                AuditAction.WORKSPACE_CREATE,
                "Workspace",
                workspace.id());
        return workspace;
    }

    /** 与成员变更共用空间行锁，在锁内复查管理权限，确保权限撤销后不能提交。 */
    @Transactional
    public Workspace updateFeatures(
            UUID workspaceId,
            WorkspaceMode mode,
            Set<WorkspaceFeature> features,
            long version,
            UUID actorId,
            RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, request);
        if (!WorkspaceFeature.valid(features)) {
            throw new ApplicationExceptions.BadRequest("制作与审核、发布与领取需要同时开启计划与缺口");
        }
        workspaces.lockMembershipChanges(workspaceId);
        access.require(workspaceId, actorId, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, request);
        Workspace updated = workspaces.updateFeatures(workspaceId, mode, features, actorId, version);
        audit.recordSuccess(
                AuditContext.actor(workspaceId, actorId, request),
                AuditAction.WORKSPACE_FEATURES_UPDATE,
                "Workspace",
                workspaceId);
        return updated;
    }

    /** 列出工作空间成员，仅限拥有成员管理权限的角色。 */
    @Transactional(readOnly = true)
    public PageResult<WorkspaceMembership> members(
            UUID workspaceId, PageRequest page, UUID actorId, RequestMetadata request) {
        WorkspaceContext context =
                access.require(workspaceId, actorId, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, request);
        audit.recordReadSuccess(
                AuditContext.actor(context.workspaceId(), context.actorId(), request),
                AuditAction.MEMBERSHIP_LIST,
                "Workspace",
                context.workspaceId());
        return PageResult.fromFetched(
                workspaces.findMembers(context.workspaceId(), page.offset(), page.fetchSize()), page);
    }

    /** 添加成员；OWNER 只能通过创建工作空间获得，不允许显式分配。 */
    @Transactional
    public WorkspaceMembership addMember(
            UUID workspaceId, String username, String role, UUID actorId, RequestMetadata request) {
        return addMember(workspaceId, username, role == null ? Set.of() : Set.of(role), actorId, request);
    }

    /** 以多角色方式添加已有用户为成员，校验操作权限、角色合法性与重复成员关系。 */
    @Transactional
    public WorkspaceMembership addMember(
            UUID workspaceId, String username, Set<String> roles, UUID actorId, RequestMetadata request) {
        WorkspaceContext context =
                access.require(workspaceId, actorId, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, request);
        // 锁定空间成员变更并在锁内复查权限，防止并发配置覆盖
        workspaces.lockMembershipChanges(workspaceId);
        access.require(workspaceId, actorId, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, request);

        Set<WorkspaceRole> assignedRoles = parseRoles(workspaces, workspaceId, roles, Set.of());
        // OWNER 只能由创建工作空间产生，禁止通过成员管理显式分配
        if (assignedRoles.contains(WorkspaceRole.OWNER)) {
            throw new ApplicationExceptions.BadRequest(ErrorMessages.INVALID_WORKSPACE_ROLE);
        }
        // 按规范化用户名查找已有用户，用户名不存在返回 404
        UserAccount user = users.findByUsername(username.trim().toLowerCase(Locale.ROOT))
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.USER_NOT_FOUND));
        // 已是成员时返回 409 冲突
        if (workspaces.findMembership(context.workspaceId(), user.id()).isPresent()) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.USER_ALREADY_WORKSPACE_MEMBER);
        }
        WorkspaceMembership membership = workspaces.addMember(
                context.workspaceId(),
                user.id(),
                user.username(),
                user.displayName(),
                assignedRoles,
                MembershipStatus.ACTIVE);
        audit.recordSuccess(
                AuditContext.subject(context.workspaceId(), context.actorId(), user.username(), request),
                AuditAction.MEMBERSHIP_ADD,
                "Membership",
                user.id());
        return membership;
    }

    /** 返回自己的角色和当前操作权，供客户端决定入口；服务端仍独立鉴权。 */
    @Transactional(readOnly = true)
    public WorkspaceMembership currentMembership(UUID workspaceId, UUID actorId, RequestMetadata request) {
        return access.requireMembership(workspaceId, actorId, request).membership();
    }

    /** 兼容仅更新角色和状态的调用，保留既有拒绝配置。 */
    @Transactional
    public WorkspaceMembership updateMember(
            UUID workspaceId,
            UUID userId,
            Set<String> roles,
            String status,
            long expectedVersion,
            UUID actorId,
            RequestMetadata request) {
        return updateMember(workspaceId, userId, roles, null, status, expectedVersion, actorId, request);
    }

    /** 成员变更在空间级锁内复查权限及最后管理员，角色与状态一起原子更新。 */
    @Transactional
    public WorkspaceMembership updateMember(
            UUID workspaceId,
            UUID userId,
            Set<String> roles,
            Set<String> deniedPermissions,
            String status,
            long expectedVersion,
            UUID actorId,
            RequestMetadata request) {
        // 权限校验后锁定空间成员变更，并在锁内复查权限与成员当前版本
        access.require(workspaceId, actorId, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, request);
        workspaces.lockMembershipChanges(workspaceId);
        WorkspaceContext context =
                access.require(workspaceId, actorId, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, request);
        WorkspaceMembership current = workspaces
                .findMembership(workspaceId, userId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.MEMBER_NOT_FOUND));
        // 乐观锁版本不一致时返回 409，提示重新读取
        if (current.lockVersion() != expectedVersion) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.MEMBERSHIP_UPDATE_CONFLICT);
        }
        Set<WorkspaceRole> assignedRoles = parseRoles(workspaces, workspaceId, roles, current.roles());
        // 不允许通过更新操作授予或移除 OWNER 身份
        if (assignedRoles.contains(WorkspaceRole.OWNER) != current.roles().contains(WorkspaceRole.OWNER)) {
            throw new ApplicationExceptions.BadRequest(ErrorMessages.OWNER_ROLE_IMMUTABLE);
        }
        MembershipStatus targetStatus;
        try {
            targetStatus = MembershipStatus.valueOf(status);
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw new ApplicationExceptions.BadRequest(ErrorMessages.INVALID_MEMBERSHIP_STATUS);
        }
        Set<WorkspacePermission> denials;
        try {
            denials = deniedPermissions == null
                    ? current.deniedPermissions()
                    : deniedPermissions.stream()
                            .map(WorkspacePermission::valueOf)
                            .collect(Collectors.toUnmodifiableSet());
        } catch (IllegalArgumentException exception) {
            throw new ApplicationExceptions.BadRequest("显式拒绝包含未知权限");
        }
        WorkspaceMembership proposed = new WorkspaceMembership(
                workspaceId,
                userId,
                current.username(),
                current.displayName(),
                assignedRoles,
                targetStatus,
                current.audienceGroups(),
                denials,
                expectedVersion);
        // 若本次变更会使当前管理员失去管理身份，则必须仍存在其他有效管理员
        if (current.isAdministrator()
                && !proposed.isAdministrator()
                && workspaces.countOtherActiveAdministrators(workspaceId, userId) == 0) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.LAST_ADMINISTRATOR_REQUIRED);
        }
        workspaces.replaceDeniedPermissions(workspaceId, userId, denials);
        WorkspaceMembership saved =
                workspaces.updateMember(workspaceId, userId, assignedRoles, targetStatus, expectedVersion);
        audit.recordSuccess(
                AuditContext.actor(workspaceId, context.actorId(), request),
                AuditAction.MEMBERSHIP_UPDATE,
                "Membership",
                userId);
        return saved;
    }

    /** 计划表单只可建议受众名称，无需授予成员列表权限。 */
    @Transactional(readOnly = true)
    public List<String> audienceNames(UUID workspaceId, String query, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.PLAN_MANAGE, request);
        audit.recordReadSuccess(
                AuditContext.actor(workspaceId, actorId, request),
                AuditAction.AUDIENCE_SEARCH,
                "Workspace",
                workspaceId);
        return workspaces.audienceNames(workspaceId, query.trim(), 20);
    }

    /**
     * 管理员选择成员时的快照，提交后不能自动替换成最新版本。
     * @param userId 当前空间内的成员账号
     * @param lockVersion 选择时的成员配置版本
     */
    public record AudienceTarget(UUID userId, long lockVersion) {}

    /** 在单一事务内先核对全部成员，再更新差异并逐人记审计。 */
    @Transactional
    public void changeAudiences(
            UUID workspaceId,
            String rawAudience,
            AudienceAction action,
            List<AudienceTarget> targets,
            UUID actorId,
            RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, request);
        workspaces.lockMembershipChanges(workspaceId);
        access.require(workspaceId, actorId, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, request);
        var seen = new HashSet<UUID>();
        var changes = new ArrayList<AudienceTarget>();
        String audience;
        try {
            audience = AudienceAction.normalize(rawAudience);
            for (var target : targets) {
                if (!seen.add(target.userId())) throw new ApplicationExceptions.BadRequest("请勿重复选择成员");
                var member = workspaces
                        .findMembership(workspaceId, target.userId())
                        .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.MEMBER_NOT_FOUND));
                if (member.lockVersion() != target.lockVersion())
                    throw new ApplicationExceptions.Conflict(ErrorMessages.MEMBERSHIP_UPDATE_CONFLICT);
                if (action.changes(member, audience)) changes.add(target);
            }
        } catch (IllegalArgumentException e) {
            throw new ApplicationExceptions.BadRequest(e.getMessage());
        }
        boolean add = action == AudienceAction.ADD;
        for (var target : changes) {
            workspaces.changeAudience(workspaceId, target.userId(), audience, add, target.lockVersion());
            audit.recordSuccess(
                    AuditContext.actor(workspaceId, actorId, request),
                    add ? AuditAction.AUDIENCE_ADD : AuditAction.AUDIENCE_REMOVE,
                    "Membership",
                    target.userId());
        }
    }

    /** 显式配置成员可领取的受众组；未配置任何受众组时不能领取受控内容。 */
    @Transactional
    public WorkspaceMembership updateAudiences(
            UUID workspaceId,
            UUID userId,
            Set<String> audiences,
            long expectedVersion,
            UUID actorId,
            RequestMetadata request) {
        // 权限校验后锁定成员变更并复查权限，避免并发覆盖受众组配置
        access.require(workspaceId, actorId, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, request);
        workspaces.lockMembershipChanges(workspaceId);
        WorkspaceContext context =
                access.require(workspaceId, actorId, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, request);
        WorkspaceMembership current = workspaces
                .findMembership(workspaceId, userId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.MEMBER_NOT_FOUND));
        // 使用乐观锁版本号校验，冲突时提示刷新
        if (current.lockVersion() != expectedVersion) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.MEMBERSHIP_UPDATE_CONFLICT);
        }
        // 受众组去空白并转为不可变集合，空值视为清空所有受众组
        Set<String> normalized = audiences == null
                ? Set.of()
                : audiences.stream().map(String::trim).collect(Collectors.toUnmodifiableSet());
        WorkspaceMembership saved = workspaces.updateAudiences(workspaceId, userId, normalized, expectedVersion);
        audit.recordSuccess(
                AuditContext.actor(workspaceId, context.actorId(), request),
                AuditAction.MEMBERSHIP_UPDATE,
                "Membership",
                userId);
        return saved;
    }

    /** 只匹配本空间的定义。停用角色可以解除或原样保留，不可新分配。 */
    static Set<WorkspaceRole> parseRoles(
            WorkspaceRepository repository, UUID workspaceId, Set<String> roles, Set<WorkspaceRole> existing) {
        if (roles == null || roles.isEmpty()) {
            throw new ApplicationExceptions.BadRequest(ErrorMessages.INVALID_WORKSPACE_ROLE);
        }
        var catalog = roles.stream().anyMatch(code -> code != null && code.startsWith("R_"))
                ? repository.customRoles(workspaceId)
                : java.util.List.<com.contentaiops.platform.domain.workspace.CustomRole>of();
        return roles.stream()
                .map(role -> WorkspaceRole.resolve(role, catalog)
                        .filter(r -> r.definition() == null || r.definition().enabled() || existing.contains(r))
                        .orElseThrow(() -> new ApplicationExceptions.BadRequest(ErrorMessages.INVALID_WORKSPACE_ROLE)))
                .collect(Collectors.toUnmodifiableSet());
    }

    /** 分页查询工作空间审计事件。 */
    @Transactional(readOnly = true)
    public PageResult<AuditEvent> audit(UUID workspaceId, PageRequest page, UUID actorId, RequestMetadata request) {
        // 仅具备审计查看权限的成员可读取工作空间审计事件
        WorkspaceContext context =
                access.require(workspaceId, actorId, WorkspacePermission.WORKSPACE_VIEW_AUDIT, request);
        return PageResult.fromFetched(
                auditEvents.findByWorkspace(context.workspaceId(), page.offset(), page.fetchSize()), page);
    }
}
