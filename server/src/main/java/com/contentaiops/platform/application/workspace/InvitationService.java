package com.contentaiops.platform.application.workspace;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.pagination.PageResult;
import com.contentaiops.platform.application.port.out.identity.UserAccountRepository;
import com.contentaiops.platform.application.port.out.workspace.InvitationRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.identity.UserAccount;
import com.contentaiops.platform.domain.workspace.MemberInvitation;
import com.contentaiops.platform.domain.workspace.MembershipStatus;
import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 站内邀请与成员配置使用同一空间锁，避免接受和重发、撤权、直接添加交错。 */
@Service
public class InvitationService {
    /** 待处理邀请。 */
    private final InvitationRepository invitations;
    /** 目标空间和成员写入端口。 */
    private final WorkspaceRepository workspaces;
    /** 绑定已注册账号，禁止按名称冒领。 */
    private final UserAccountRepository users;
    /** 当前成员权限。 */
    private final WorkspaceAccessService access;
    /** 记录签发、作废和接受结果。 */
    private final AuditService audit;
    /** 统一判断到期时间。 */
    private final Clock clock;

    /** 注入账号、空间、邀请及审计依赖。 */
    public InvitationService(
            InvitationRepository invitations,
            WorkspaceRepository workspaces,
            UserAccountRepository users,
            WorkspaceAccessService access,
            AuditService audit,
            Clock clock) {
        this.invitations = invitations;
        this.workspaces = workspaces;
        this.users = users;
        this.access = access;
        this.audit = audit;
        this.clock = clock;
    }

    /** 收件箱只按当前登录主体查找，不接受客户端指定收件人。 */
    @Transactional(readOnly = true)
    public PageResult<MemberInvitation> inbox(UUID actorId, PageRequest page) {
        return PageResult.fromFetched(
                invitations.inbox(actorId, OffsetDateTime.now(clock), page.offset(), page.fetchSize()), page);
    }

    /** 管理员查看空间待处理邀请，包含可重新签发的过期项。 */
    @Transactional(readOnly = true)
    public PageResult<MemberInvitation> list(
            UUID workspaceId, PageRequest page, UUID actorId, RequestMetadata request) {
        var context = access.require(workspaceId, actorId, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, request);
        return PageResult.fromFetched(invitations.list(context.workspaceId(), page.offset(), page.fetchSize()), page);
    }

    /** 签发不修改成员关系，重复提交不会覆盖已有邀请。 */
    @Transactional
    public MemberInvitation issue(
            UUID workspaceId,
            String username,
            Set<String> roles,
            Set<String> audiences,
            UUID actorId,
            RequestMetadata request) {
        var context = lockManager(workspaceId, actorId, request);
        var user = users.findByUsername(username.trim().toLowerCase(Locale.ROOT))
                .filter(UserAccount::isActive)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.USER_NOT_FOUND));
        requireNonMember(context.workspaceId(), user.id());
        if (invitations.exists(workspaceId, user.id())) throw new ApplicationExceptions.Conflict("已存在邀请，请重发或先撤销");
        var workspace = workspaces.findById(workspaceId).orElseThrow(InvitationService::missing);
        MemberInvitation invitation;
        try {
            invitation = MemberInvitation.issue(
                    workspaceId,
                    workspace.name(),
                    user.id(),
                    user.username(),
                    actorId,
                    WorkspaceApplicationService.parseRoles(workspaces, workspaceId, roles, Set.of()),
                    audiences,
                    OffsetDateTime.now(clock));
        } catch (IllegalArgumentException e) {
            throw new ApplicationExceptions.BadRequest(e.getMessage());
        }
        return save(invitation, AuditAction.INVITATION_ISSUE, request);
    }

    /** 重发沿用原受众和角色，同时替换标识、签发人及有效期。 */
    @Transactional
    public MemberInvitation reissue(UUID workspaceId, UUID id, UUID actorId, RequestMetadata request) {
        var context = lockManager(workspaceId, actorId, request);
        var old = invitations.find(context.workspaceId(), id).orElseThrow(InvitationService::missing);
        requireNonMember(workspaceId, old.recipientId());
        if (old.roles().stream()
                .anyMatch(
                        role -> role.definition() != null && !role.definition().enabled()))
            throw new ApplicationExceptions.Conflict("角色已停用，请撤销邀请并重新分配");
        invitations.remove(workspaceId, id);
        var replacement = MemberInvitation.issue(
                workspaceId,
                old.workspaceName(),
                old.recipientId(),
                old.username(),
                actorId,
                old.roles(),
                old.audienceGroups(),
                OffsetDateTime.now(clock));
        return save(replacement, AuditAction.INVITATION_REISSUE, request);
    }

    /** 即时撤销指定签发，过时操作不影响新邀请。 */
    @Transactional
    public void revoke(UUID workspaceId, UUID id, UUID actorId, RequestMetadata request) {
        var context = lockManager(workspaceId, actorId, request);
        var current = invitations.find(context.workspaceId(), id).orElseThrow(InvitationService::missing);
        invitations.remove(context.workspaceId(), current.id());
        audit.recordSuccess(
                AuditContext.subject(workspaceId, actorId, current.username(), request),
                AuditAction.INVITATION_REVOKE,
                "Invitation",
                id);
    }

    /** 接受前复查指定账号、到期时间、签发人权限及成员唯一性，停用成员不能经邀请恢复。 */
    @Transactional
    public WorkspaceMembership accept(UUID workspaceId, UUID id, UUID actorId, RequestMetadata request) {
        workspaces.lockMembershipChanges(workspaceId);
        var invitation = invitations
                .find(workspaceId, id)
                .filter(i -> i.recipientId().equals(actorId))
                .orElse(null);
        var actor = AuditContext.actor(workspaceId, actorId, request);
        if (invitation == null) {
            audit.recordDenied(actor, AuditAction.INVITATION_ACCEPT, "Invitation", id);
            throw missing();
        }
        if (invitation.expiredAt(OffsetDateTime.now(clock))
                || invitation.roles().stream()
                        .anyMatch(role -> role.definition() != null
                                && (!role.definition().enabled()
                                        || role.definition().updatedAt().isAfter(invitation.issuedAt())))
                || access.findMembership(workspaceId, invitation.issuerId())
                        .filter(WorkspaceMembership::isAdministrator)
                        .isEmpty()) {
            audit.recordDenied(actor, AuditAction.INVITATION_ACCEPT, "Invitation", id);
            throw new ApplicationExceptions.Conflict("邀请已失效，请联系管理员重新签发");
        }
        requireNonMember(workspaceId, actorId);
        var user = users.findById(actorId).filter(UserAccount::isActive).orElseThrow(InvitationService::missing);
        var membership = workspaces.addMember(
                workspaceId,
                user.id(),
                user.username(),
                user.displayName(),
                invitation.roles(),
                MembershipStatus.ACTIVE);
        if (!invitation.audienceGroups().isEmpty()) {
            membership = workspaces.updateAudiences(
                    workspaceId, actorId, invitation.audienceGroups(), membership.lockVersion());
        }
        audit.recordSuccess(actor, AuditAction.INVITATION_ACCEPT, "Invitation", id);
        audit.recordSuccess(actor, AuditAction.MEMBERSHIP_ADD, "Membership", actorId);
        return membership;
    }

    /** 未授权请求不占成员锁，拿到锁后复核权限。 */
    private WorkspaceContext lockManager(UUID workspaceId, UUID actorId, RequestMetadata request) {
        access.require(workspaceId, actorId, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, request);
        workspaces.lockMembershipChanges(workspaceId);
        return access.require(workspaceId, actorId, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, request);
    }

    /** 已有成员必须走配置变更流程。 */
    private void requireNonMember(UUID workspaceId, UUID recipientId) {
        if (workspaces.findMembership(workspaceId, recipientId).isPresent())
            throw new ApplicationExceptions.Conflict(ErrorMessages.USER_ALREADY_WORKSPACE_MEMBER);
    }

    /** 同事务记录签发人和受邀账号。 */
    private MemberInvitation save(MemberInvitation invitation, AuditAction action, RequestMetadata request) {
        invitations.insert(invitation);
        audit.recordSuccess(
                AuditContext.subject(invitation.workspaceId(), invitation.issuerId(), invitation.username(), request),
                action,
                "Invitation",
                invitation.id());
        return invitation;
    }

    /** 未命中和非本人请求统一隐藏邀请信息。 */
    private static ApplicationExceptions.NotFound missing() {
        return new ApplicationExceptions.NotFound("邀请不存在或已失效");
    }
}
