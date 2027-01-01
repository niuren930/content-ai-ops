package com.contentaiops.platform.infrastructure.persistence.repository;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.domain.asset.ContentTypeRule;
import com.contentaiops.platform.domain.workspace.CustomRole;
import com.contentaiops.platform.domain.workspace.MembershipStatus;
import com.contentaiops.platform.domain.workspace.Workspace;
import com.contentaiops.platform.domain.workspace.WorkspaceFeature;
import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspaceMode;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import com.contentaiops.platform.domain.workspace.WorkspaceUnit;
import com.contentaiops.platform.infrastructure.mapper.CustomRoleMapper;
import com.contentaiops.platform.infrastructure.mapper.MembershipMapper;
import com.contentaiops.platform.infrastructure.mapper.WorkspaceMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.MembershipEntity;
import com.contentaiops.platform.infrastructure.persistence.entity.WorkspaceEntity;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;

/** 工作空间持久化适配器。 */
@Repository
public class WorkspaceRepositoryImpl implements WorkspaceRepository {
    private final WorkspaceMapper workspaceMapper;
    private final MembershipMapper membershipMapper;
    private final Clock clock;
    /** 空间内自定义角色的持久化映射。 */
    private final CustomRoleMapper roleMapper;
    /** 资料类型的不可变定义与版本内容使用相同的 JSON 编解码。 */
    private final ObjectMapper json;

    /** 分页查询工作空间内有效的审核员成员并还原为领域对象。 */
    public List<WorkspaceMembership> findReviewers(UUID workspaceId, long offset, int limit) {
        return hydrate(workspaceId, membershipMapper.reviewers(workspaceId, offset, limit));
    }

    /** 创建工作空间持久化适配器并注入工作空间、成员 Mapper 与时钟。 */
    public WorkspaceRepositoryImpl(
            WorkspaceMapper workspaceMapper,
            MembershipMapper membershipMapper,
            Clock clock,
            CustomRoleMapper roleMapper,
            ObjectMapper json) {
        this.json = json;
        this.roleMapper = roleMapper;
        this.workspaceMapper = workspaceMapper;
        this.membershipMapper = membershipMapper;
        this.clock = clock;
    }

    /** 无法解析的配置不能按无约束处理。 */
    private ContentTypeRule decodeRule(String value) {
        try {
            return json.readValue(value, ContentTypeRule.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("读取资料类型失败", ex);
        }
    }

    /** 只返回每种类型的最新定义。 */
    @Override
    public List<ContentTypeRule> contentTypes(UUID workspaceId) {
        return workspaceMapper.contentTypes(workspaceId).stream()
                .map(this::decodeRule)
                .toList();
    }

    /** 查询未注册的类型时保留兼容行为。 */
    @Override
    public Optional<ContentTypeRule> contentType(UUID workspaceId, String code) {
        return Optional.ofNullable(workspaceMapper.contentType(workspaceId, code))
                .map(this::decodeRule);
    }

    /** 完整保存本次定义，由应用事务负责与审计一并提交。 */
    @Override
    public void appendContentType(UUID workspaceId, ContentTypeRule rule, UUID actor) {
        try {
            workspaceMapper.appendContentType(
                    workspaceId, rule.code(), rule.revision(), json.writeValueAsString(rule), actor);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("保存资料类型失败", ex);
        }
    }

    /** 创建开通空间并同步写入创建者的 OWNER 成员关系。 */
    @Override
    public Workspace create(
            String name,
            String timezone,
            UUID actorUserId,
            WorkspaceMode mode,
            boolean joinAsProducer,
            Set<WorkspaceFeature> features,
            String templateCode) {
        OffsetDateTime now = OffsetDateTime.now(clock);
        WorkspaceEntity workspace = new WorkspaceEntity();
        workspace.setId(UUID.randomUUID());
        workspace.setName(name);
        workspace.setTimezone(timezone);
        workspace.setWorkspaceMode(mode.name());
        workspace.setEnabledFeatures(encodeFeatures(features));
        workspace.setTemplateCode(templateCode);
        workspace.setCreatedAt(now);
        workspace.setUpdatedAt(now);
        workspace.setCreatedBy(actorUserId.toString());
        workspace.setUpdatedBy(actorUserId.toString());
        workspace.setLockVersion(0L);
        workspaceMapper.insert(workspace);

        // 同步为创建者写入 OWNER 成员关系与角色关联，确保工作空间至少有一名管理员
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
        if (joinAsProducer) membershipMapper.insertRole(workspace.getId(), actorUserId, WorkspaceRole.PRODUCER.name());
        return toDomain(workspace);
    }

    /** 核对空间版本，拒绝覆盖其他管理员刚提交的设置。 */
    @Override
    public Workspace updateFeatures(
            UUID workspaceId, WorkspaceMode mode, Set<WorkspaceFeature> features, UUID actorId, long version) {
        if (workspaceMapper.updateFeatures(
                        workspaceId, mode.name(), encodeFeatures(features), actorId.toString(), version)
                != 1) {
            throw new ApplicationExceptions.Conflict("工作空间设置已更新，请刷新后重试");
        }
        return findById(workspaceId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.RESOURCE_NOT_FOUND));
    }

    /** 稳定保存模块代码，空串表示仅基础功能。 */
    private static String encodeFeatures(Set<WorkspaceFeature> features) {
        return features.stream().sorted().map(Enum::name).collect(Collectors.joining(","));
    }

    /** 空间与成员投影使用同一解析规则。 */
    private static Set<WorkspaceFeature> decodeFeatures(String codes) {
        if (codes.isEmpty()) return Set.of();
        return Arrays.stream(codes.split(",")).map(WorkspaceFeature::valueOf).collect(Collectors.toUnmodifiableSet());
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
        return hydrate(workspaceId, membershipMapper.selectForUser(workspaceId, userId)).stream()
                .findFirst();
    }

    /** 按工作空间分页查询成员列表。 */
    @Override
    public List<WorkspaceMembership> findMembers(UUID workspaceId, long offset, int limit) {
        return hydrate(workspaceId, membershipMapper.selectMembers(workspaceId, null, offset, limit));
    }

    /** 批量装配目标受众成员的角色与显式拒绝项。 */
    @Override
    public List<WorkspaceMembership> findAudienceMembers(UUID workspaceId, String audience, long offset, int limit) {
        return hydrate(workspaceId, membershipMapper.selectMembers(workspaceId, audience, offset, limit));
    }

    /** 分页查询制作单可指派或审核的候选成员（PRODUCER/REVIEWER）。 */
    @Override
    public List<WorkspaceMembership> findWorkOrderCandidates(UUID workspaceId, long offset, int limit) {
        return hydrate(workspaceId, membershipMapper.workOrderCandidates(workspaceId, offset, limit));
    }

    /** 批量查询工作空间内用户的展示名称映射，空集合直接返回空映射。 */
    @Override
    public Map<UUID, String> findUserDisplayNames(UUID workspaceId, Collection<UUID> userIds) {
        // 空用户集合直接返回，避免构造非法 IN 查询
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
        // 取排序后的首个角色作为主角色代码
        entity.setRoleCode(roles.stream().sorted().findFirst().orElseThrow().name());
        entity.setLockVersion(0L);
        entity.setStatus(status.name());
        entity.setCreatedAt(OffsetDateTime.now(clock));
        try {
            membershipMapper.insert(entity);
        } catch (DuplicateKeyException duplicate) {
            throw UniqueConstraintConflict.translate(
                    duplicate,
                    ErrorMessages.USER_ALREADY_WORKSPACE_MEMBER,
                    "membership_workspace_user_key",
                    "membership_workspace_id_subject_key");
        }
        membershipMapper.clearInvitation(workspaceId, userId);
        // 写入多角色关联记录
        for (WorkspaceRole role : roles) {
            membershipMapper.insertRole(workspaceId, userId, role.name());
        }
        return findMembership(workspaceId, userId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.MEMBER_NOT_FOUND));
    }

    /** 锁定工作空间行以串行化成员配置变更，工作空间不存在时抛出未找到异常。 */
    @Override
    public void lockMembershipChanges(UUID workspaceId) {
        // 行锁未命中说明工作空间不存在
        if (membershipMapper.lockWorkspace(workspaceId) == null) {
            throw new ApplicationExceptions.NotFound(ErrorMessages.RESOURCE_NOT_FOUND);
        }
    }

    /** 锁定工作空间行以串行化资格校验，工作空间不存在时抛出未找到异常。 */
    @Override
    public void lockQualification(UUID workspaceId) {
        // 行锁未命中说明工作空间不存在
        if (workspaceMapper.lockQualification(workspaceId) == null) {
            throw new ApplicationExceptions.NotFound(ErrorMessages.RESOURCE_NOT_FOUND);
        }
    }

    /** 统计除指定用户外有效管理员（OWNER/ADMIN）数量。 */
    @Override
    public long countOtherActiveAdministrators(UUID workspaceId, UUID excludedUserId) {
        return membershipMapper.countOtherAdministrators(workspaceId, excludedUserId);
    }

    /** 以乐观锁更新成员角色与状态，冲突时抛出异常；随后重建角色关联并返回最新成员关系。 */
    @Override
    public WorkspaceMembership updateMember(
            UUID workspaceId, UUID userId, Set<WorkspaceRole> roles, MembershipStatus status, long expectedVersion) {
        // 取排序后的首个角色作为主角色代码
        String primaryRole = roles.stream().sorted().findFirst().orElseThrow().name();
        // 以乐观锁更新主角色与状态，版本不匹配时抛出并发冲突
        if (membershipMapper.updateConfiguration(workspaceId, userId, primaryRole, status.name(), expectedVersion)
                != 1) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.MEMBERSHIP_UPDATE_CONFLICT);
        }
        // 重建成员角色关联集合
        membershipMapper.deleteRoles(workspaceId, userId);
        for (WorkspaceRole role : roles) {
            membershipMapper.insertRole(workspaceId, userId, role.name());
        }
        // 回查最新成员关系
        return findMembership(workspaceId, userId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.MEMBER_NOT_FOUND));
    }

    /** 替换拒绝集合，调用方持有空间成员锁并负责提交配置版本和审计。 */
    @Override
    public void replaceDeniedPermissions(
            UUID workspaceId,
            UUID userId,
            Set<com.contentaiops.platform.domain.workspace.WorkspacePermission> permissions) {
        membershipMapper.deleteDenials(workspaceId, userId);
        for (var permission : permissions) membershipMapper.insertDenial(workspaceId, userId, permission.name());
    }

    /** 仅返回空间内已有受众组名称。 */
    @Override
    public List<String> audienceNames(UUID workspaceId, String query, int limit) {
        return membershipMapper.audienceNames(workspaceId, query, limit);
    }

    /** 以增量修改代替逐成员重建关联，版本冲突或实际行数异常时回滚整个批次。 */
    @Override
    public void changeAudience(UUID workspaceId, UUID userId, String audience, boolean add, long expectedVersion) {
        if (membershipMapper.touchConfiguration(workspaceId, userId, expectedVersion) != 1)
            throw new ApplicationExceptions.Conflict(ErrorMessages.MEMBERSHIP_UPDATE_CONFLICT);
        int affected = add
                ? membershipMapper.insertAudience(workspaceId, userId, audience)
                : membershipMapper.deleteAudience(workspaceId, userId, audience);
        if (affected != 1) throw new ApplicationExceptions.Conflict(ErrorMessages.MEMBERSHIP_UPDATE_CONFLICT);
    }

    /** 以乐观锁递增成员配置版本并重建受众组关联，冲突时抛出异常；返回最新成员关系。 */
    @Override
    public WorkspaceMembership updateAudiences(
            UUID workspaceId, UUID userId, Set<String> audiences, long expectedVersion) {
        // 以乐观锁校验并递增成员配置版本
        if (membershipMapper.touchConfiguration(workspaceId, userId, expectedVersion) != 1) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.MEMBERSHIP_UPDATE_CONFLICT);
        }
        // 重建受众组关联集合
        membershipMapper.deleteAudiences(workspaceId, userId);
        for (String audience : audiences) {
            membershipMapper.insertAudience(workspaceId, userId, audience);
        }
        // 回查最新成员关系
        return findMembership(workspaceId, userId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.MEMBER_NOT_FOUND));
    }

    /** 将工作空间实体还原为领域对象。 */
    private Workspace toDomain(WorkspaceEntity entity) {
        return new Workspace(
                entity.getId(),
                entity.getName(),
                entity.getTimezone(),
                entity.getCreatedAt(),
                WorkspaceMode.valueOf(entity.getWorkspaceMode()),
                decodeFeatures(entity.getEnabledFeatures()),
                entity.getLockVersion(),
                entity.getTemplateCode());
    }

    /** 解析角色时先核对空间，仅含内置角色的成员无需读取额外目录。 */
    @Override
    public List<CustomRole> customRoles(UUID workspaceId) {
        return roleMapper.list(workspaceId).stream()
                .map(CustomRoleMapper.Row::domain)
                .toList();
    }

    /** 仅在角色关联中含有自定义代码时追加一次目录查询，分页共享快照。 */
    private List<WorkspaceMembership> hydrate(UUID ws, List<MembershipEntity> rows) {
        List<CustomRole> catalog =
                rows.stream().anyMatch(row -> row.getRoleCodes().contains("R_")) ? customRoles(ws) : List.of();
        return rows.stream().map(row -> toMembership(row, catalog)).toList();
    }

    /** 角色、关联成员的版本和审计共用同一事务。 */
    @Override
    public void saveRole(CustomRole role, Long expectedVersion) {
        String grants = role.permissions().stream().sorted().map(Enum::name).collect(Collectors.joining(","));
        try {
            if (expectedVersion == null) roleMapper.insert(role, grants);
            else {
                if (roleMapper.update(role, grants, expectedVersion) != 1)
                    throw new ApplicationExceptions.Conflict("角色已修改，请刷新重试");
                roleMapper.expireMembers(role.workspaceId(), role.id());
            }
        } catch (DuplicateKeyException e) {
            throw new ApplicationExceptions.Conflict("该空间已有同名角色");
        }
    }

    /** 保留仍被成员或邀请引用的角色。 */
    @Override
    public void deleteRole(UUID workspaceId, UUID roleId, long version) {
        if (roleMapper.delete(workspaceId, roleId, version) != 1)
            throw new ApplicationExceptions.Conflict("角色已变更或仍有关联成员、邀请，请刷新并先解除关联");
    }

    /** 将成员实体还原为领域对象，并校验数据库中的角色和状态枚举。 */
    private WorkspaceMembership toMembership(MembershipEntity entity, List<CustomRole> catalog) {
        return new WorkspaceMembership(
                entity.getWorkspaceId(),
                entity.getUserId(),
                entity.getUsername(),
                entity.getDisplayName(),
                // 逗号拼接的角色代码拆分为不可变角色集合
                Arrays.stream(entity.getRoleCodes().split(","))
                        .map(code -> WorkspaceRole.resolve(code, catalog).orElseThrow())
                        .collect(Collectors.toUnmodifiableSet()),
                MembershipStatus.valueOf(entity.getStatus()),
                // 受众组为空时还原为空集合，否则拆分逗号列表
                entity.getAudienceGroups() == null || entity.getAudienceGroups().isBlank()
                        ? Set.of()
                        : Arrays.stream(entity.getAudienceGroups().split(",")).collect(Collectors.toUnmodifiableSet()),
                entity.getDeniedPermissions() == null
                                || entity.getDeniedPermissions().isBlank()
                        ? Set.of()
                        : Arrays.stream(entity.getDeniedPermissions().split(","))
                                .map(com.contentaiops.platform.domain.workspace.WorkspacePermission::valueOf)
                                .collect(Collectors.toUnmodifiableSet()),
                entity.getLockVersion(),
                decodeFeatures(entity.getEnabledFeatures()),
                entity.unitId);
    }

    /** 查询空间单位目录。 */
    @Override
    public List<WorkspaceUnit> units(UUID ws, long offset, int limit) {
        return workspaceMapper.units(ws, offset, limit);
    }
    /** 取得本空间的单位配置。 */
    @Override
    public Optional<WorkspaceUnit> unit(UUID ws, UUID id) {
        return Optional.ofNullable(workspaceMapper.unit(ws, id));
    }
    /** 保留停用成员的当前归属。 */
    @Override
    public boolean hasUnitMembers(UUID ws, UUID id) {
        return workspaceMapper.hasUnitMembers(ws, id);
    }
    /** 新单位版本为零，修改时须逐版递增，重名统一报告冲突。 */
    @Override
    public void saveUnit(WorkspaceUnit unit) {
        try {
            if (unit.lockVersion() == 0) workspaceMapper.insertUnit(unit);
            else if (workspaceMapper.updateUnit(unit) != 1) throw new ApplicationExceptions.Conflict("单位已变更，请刷新后再试");
        } catch (DuplicateKeyException duplicate) {
            throw new ApplicationExceptions.Conflict("该空间已有同名单位");
        }
    }
    /** 成员配置和组织归属在同一事务写入，任意冲突令整批回滚。 */
    @Override
    public void changeUnit(UUID ws, UUID unitId, UUID user, long version, boolean assign) {
        if (membershipMapper.touchConfiguration(ws, user, version) != 1)
            throw new ApplicationExceptions.Conflict(ErrorMessages.MEMBERSHIP_UPDATE_CONFLICT);
        int changed =
                assign ? workspaceMapper.assignUnit(ws, unitId, user) : workspaceMapper.removeUnit(ws, unitId, user);
        if (changed != 1) throw new ApplicationExceptions.Conflict(ErrorMessages.MEMBERSHIP_UPDATE_CONFLICT);
    }
}
