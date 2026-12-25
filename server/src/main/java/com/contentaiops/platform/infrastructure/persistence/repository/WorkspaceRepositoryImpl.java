package com.contentaiops.platform.infrastructure.persistence.repository;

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
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

/** 工作空间持久化适配器。 */
@Repository
public class WorkspaceRepositoryImpl implements WorkspaceRepository {
    private final WorkspaceMapper workspaceMapper;
    private final MembershipMapper membershipMapper;
    private final Clock clock;

    public WorkspaceRepositoryImpl(WorkspaceMapper workspaceMapper, MembershipMapper membershipMapper, Clock clock) {
        this.workspaceMapper = workspaceMapper;
        this.membershipMapper = membershipMapper;
        this.clock = clock;
    }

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
        owner.setCreatedAt(now);
        membershipMapper.insert(owner);
        return toDomain(workspace);
    }

    @Override
    public List<Workspace> findForUser(UUID userId, long offset, int limit) {
        return workspaceMapper.selectForUser(userId, offset, limit).stream()
                .map(this::toDomain)
                .toList();
    }

    @Override
    public Optional<Workspace> findById(UUID id) {
        return Optional.ofNullable(workspaceMapper.selectById(id)).map(this::toDomain);
    }

    @Override
    public Optional<WorkspaceMembership> findMembership(UUID workspaceId, UUID userId) {
        return membershipMapper.selectForUser(workspaceId, userId).stream()
                .findFirst()
                .map(this::toMembership);
    }

    @Override
    public List<WorkspaceMembership> findMembers(UUID workspaceId, long offset, int limit) {
        return membershipMapper.selectMembers(workspaceId, offset, limit).stream()
                .map(this::toMembership)
                .toList();
    }

    @Override
    public WorkspaceMembership addMember(
            UUID workspaceId,
            UUID userId,
            String username,
            String displayName,
            WorkspaceRole role,
            MembershipStatus status) {
        MembershipEntity entity = new MembershipEntity();
        entity.setId(UUID.randomUUID());
        entity.setWorkspaceId(workspaceId);
        entity.setUserId(userId);
        entity.setSubject(userId.toString());
        entity.setRoleCode(role.name());
        entity.setStatus(status.name());
        entity.setCreatedAt(OffsetDateTime.now(clock));
        membershipMapper.insert(entity);
        return new WorkspaceMembership(workspaceId, userId, username, displayName, role, status);
    }

    private Workspace toDomain(WorkspaceEntity entity) {
        return new Workspace(entity.getId(), entity.getName(), entity.getTimezone(), entity.getCreatedAt());
    }

    private WorkspaceMembership toMembership(MembershipEntity entity) {
        return new WorkspaceMembership(
                entity.getWorkspaceId(),
                entity.getUserId(),
                entity.getUsername(),
                entity.getDisplayName(),
                WorkspaceRole.fromDatabase(entity.getRoleCode()),
                MembershipStatus.valueOf(entity.getStatus()));
    }
}
