package com.contentaiops.platform.infrastructure.persistence.repository;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.domain.workspace.MembershipStatus;
import com.contentaiops.platform.domain.workspace.Workspace;
import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import com.contentaiops.platform.infrastructure.mapper.MembershipMapper;
import com.contentaiops.platform.infrastructure.mapper.WorkspaceMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.MembershipEntity;
import com.contentaiops.platform.infrastructure.persistence.entity.WorkspaceEntity;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Repository;

/** 工作空间持久化适配器。 */
@Repository
public class WorkspaceRepositoryImpl implements WorkspaceRepository {
    private final WorkspaceMapper workspaceMapper;
    private final MembershipMapper membershipMapper;
    private final Clock clock;

    public List<WorkspaceMembership> findReviewers(UUID workspaceId, long offset, int limit) {
        return membershipMapper.reviewers(workspaceId, offset, limit).stream()
                .map(this::toMembership)
                .toList();
    }

    /** 创建工作空间持久化适配器并注入工作空间、成员 Mapper 与时钟。 */
    public WorkspaceRepositoryImpl(WorkspaceMapper workspaceMapper, MembershipMapper membershipMapper, Clock clock) {
        this.workspaceMapper = workspaceMapper;
        this.membershipMapper = membershipMapper;
        this.clock = clock;
    }

    /** 创建开通空间并同步写入创建者的 OWNER 成员关系。 */
    @Override
    public Workspace create(String name, String timezone, UUID actorUserId) {
        OffsetDateTime now = OffsetDateTime.now(clock);
        WorkspaceEntity workspace = new WorkspaceEntity();
        workspace.setId(UUID.randomUUID());
        workspace.setName(name);
        workspace.setTimezone(timezone);
        workspace.setCreatedAt(now);
        workspace.setUpdatedAt(now);
        workspace.setCreatedBy(actorUserId.toString());
        workspace.setUpdatedBy(actorUserId.toString());
        workspace.setLockVersion(0L);
        workspaceMapper.insert(workspace);

        MembershipEntity owner = new MembershipEntity();
        owner.setId(UUID.randomUUID());
        owner.setWorkspaceId(workspace.getId());
        owner.setUserId(actorUserId);
        owner.setSubject(actorUserId.toString());
        owner.setRoleCode(WorkspaceRole.OWNER.name());
        owner.setStatus(MembershipStatus.ACTIVE.name());
        owner.setLockVersion(0L);
        owner.setCreatedAt(now);
        membershipMapper.insert(owner);
        membershipMapper.insertRole(workspace.getId(), actorUserId, WorkspaceRole.OWNER.name());
        return toDomain(workspace);
    }

    /** 分页查询用户有效参与的工作空间。 */
    @Override
    public List<Workspace> findForUser(UUID userId, long offset, int limit) {
        return workspaceMapper.selectForUser(userId, offset, limit).stream()
                .map(this::toDomain)
                .toList();
    }

    /** 按工作空间 ID 查询工作空间。 */
    @Override
    public Optional<Workspace> findById(UUID id) {
        return Optional.ofNullable(workspaceMapper.selectById(id)).map(this::toDomain);
    }

    /** 按工作空间与用户 ID 查询成员关系。 */
    @Override
    public Optional<WorkspaceMembership> findMembership(UUID workspaceId, UUID userId) {
        return membershipMapper.selectForUser(workspaceId, userId).stream()
                .findFirst()
                .map(this::toMembership);
    }

    /** 按工作空间分页查询成员列表。 */
    @Override
    public List<WorkspaceMembership> findMembers(UUID workspaceId, long offset, int limit) {
        return membershipMapper.selectMembers(workspaceId, offset, limit).stream()
                .map(this::toMembership)
                .toList();
    }

    @Override
    public List<WorkspaceMembership> findWorkOrderCandidates(UUID workspaceId, long offset, int limit) {
        return membershipMapper.workOrderCandidates(workspaceId, offset, limit).stream()
                .map(this::toMembership)
                .toList();
    }

    @Override
    public Map<UUID, String> findUserDisplayNames(UUID workspaceId, Collection<UUID> userIds) {
        if (userIds == null || userIds.isEmpty()) return Map.of();
        return membershipMapper.userDisplayNames(workspaceId, userIds).stream()
                .collect(Collectors.toMap(row -> row.id, row -> row.displayName));
    }

    /** 写入新的成员关系，并返回领域对象。 */
    @Override
    public WorkspaceMembership addMember(
            UUID workspaceId,
            UUID userId,
            String username,
            String displayName,
            Set<WorkspaceRole> roles,
            MembershipStatus status) {
        MembershipEntity entity = new MembershipEntity();
        entity.setId(UUID.randomUUID());
        entity.setWorkspaceId(workspaceId);
        entity.setUserId(userId);
        entity.setSubject(userId.toString());
        entity.setRoleCode(roles.stream().sorted().findFirst().orElseThrow().name());
        entity.setLockVersion(0L);
        entity.setStatus(status.name());
        entity.setCreatedAt(OffsetDateTime.now(clock));
        membershipMapper.insert(entity);
        for (WorkspaceRole role : roles) {
            membershipMapper.insertRole(workspaceId, userId, role.name());
        }
        return new WorkspaceMembership(workspaceId, userId, username, displayName, roles, status, 0L);
    }

    @Override
    public void lockMembershipChanges(UUID workspaceId) {
        if (membershipMapper.lockWorkspace(workspaceId) == null) {
            throw new ApplicationExceptions.NotFound(ErrorMessages.RESOURCE_NOT_FOUND);
        }
    }

    @Override
    public void lockQualification(UUID workspaceId) {
        if (workspaceMapper.lockQualification(workspaceId) == null) {
            throw new ApplicationExceptions.NotFound(ErrorMessages.RESOURCE_NOT_FOUND);
        }
    }

    @Override
    public long countOtherActiveAdministrators(UUID workspaceId, UUID excludedUserId) {
        return membershipMapper.countOtherAdministrators(workspaceId, excludedUserId);
    }

    @Override
    public WorkspaceMembership updateMember(
            UUID workspaceId, UUID userId, Set<WorkspaceRole> roles, MembershipStatus status, long expectedVersion) {
        String primaryRole = roles.stream().sorted().findFirst().orElseThrow().name();
        if (membershipMapper.updateConfiguration(workspaceId, userId, primaryRole, status.name(), expectedVersion)
                != 1) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.MEMBERSHIP_UPDATE_CONFLICT);
        }
        membershipMapper.deleteRoles(workspaceId, userId);
        for (WorkspaceRole role : roles) {
            membershipMapper.insertRole(workspaceId, userId, role.name());
        }
        return findMembership(workspaceId, userId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.MEMBER_NOT_FOUND));
    }

    @Override
    public WorkspaceMembership updateAudiences(
            UUID workspaceId, UUID userId, Set<String> audiences, long expectedVersion) {
        if (membershipMapper.touchConfiguration(workspaceId, userId, expectedVersion) != 1) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.MEMBERSHIP_UPDATE_CONFLICT);
        }
        membershipMapper.deleteAudiences(workspaceId, userId);
        for (String audience : audiences) {
            membershipMapper.insertAudience(workspaceId, userId, audience);
        }
        return findMembership(workspaceId, userId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.MEMBER_NOT_FOUND));
    }

    /** 将工作空间实体还原为领域对象。 */
    private Workspace toDomain(WorkspaceEntity entity) {
        return new Workspace(entity.getId(), entity.getName(), entity.getTimezone(), entity.getCreatedAt());
    }

    /** 将成员实体还原为领域对象，并校验数据库中的角色和状态枚举。 */
    private WorkspaceMembership toMembership(MembershipEntity entity) {
        return new WorkspaceMembership(
                entity.getWorkspaceId(),
                entity.getUserId(),
                entity.getUsername(),
                entity.getDisplayName(),
                Arrays.stream(entity.getRoleCodes().split(","))
                        .map(WorkspaceRole::fromDatabase)
                        .collect(Collectors.toUnmodifiableSet()),
                MembershipStatus.valueOf(entity.getStatus()),
                entity.getAudienceGroups() == null || entity.getAudienceGroups().isBlank()
                        ? Set.of()
                        : Arrays.stream(entity.getAudienceGroups().split(",")).collect(Collectors.toUnmodifiableSet()),
                entity.getLockVersion());
    }
}
