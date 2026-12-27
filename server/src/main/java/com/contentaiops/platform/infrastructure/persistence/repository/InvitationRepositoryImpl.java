package com.contentaiops.platform.infrastructure.persistence.repository;

import com.contentaiops.platform.application.port.out.workspace.InvitationRepository;
import com.contentaiops.platform.domain.workspace.MemberInvitation;
import com.contentaiops.platform.infrastructure.mapper.InvitationMapper;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Repository;

/** 站内邀请持久化适配器，负责角色与受众编码。 */
@Repository
public class InvitationRepositoryImpl implements InvitationRepository {
    /** 仅访问指定空间或收件账号的记录。 */
    private final InvitationMapper mapper;

    /** 注入邀请查询。 */
    public InvitationRepositoryImpl(InvitationMapper mapper) {
        this.mapper = mapper;
    }

    /** 保存冻结的授权组合。 */
    @Override
    public void insert(MemberInvitation i) {
        mapper.insert(
                i,
                i.roles().stream().map(Enum::name).sorted().collect(Collectors.joining(",")),
                String.join(",", i.audienceGroups()));
    }

    /** 按空间和标识还原当前邀请。 */
    @Override
    public Optional<MemberInvitation> find(UUID workspaceId, UUID id) {
        return Optional.ofNullable(mapper.find(workspaceId, id)).map(InvitationMapper.Row::invitation);
    }

    /** 已过期但尚未处理的邀请也占用签发位置。 */
    @Override
    public boolean exists(UUID workspaceId, UUID userId) {
        return mapper.exists(workspaceId, userId);
    }

    /** 作废本次签发。 */
    @Override
    public void remove(UUID workspaceId, UUID id) {
        mapper.remove(workspaceId, id);
    }

    /** 分页列出空间邀请。 */
    @Override
    public List<MemberInvitation> list(UUID workspaceId, long offset, int limit) {
        return mapper.list(workspaceId, offset, limit).stream()
                .map(InvitationMapper.Row::invitation)
                .toList();
    }

    /** 分页列出本人有效邀请。 */
    @Override
    public List<MemberInvitation> inbox(UUID userId, OffsetDateTime now, long offset, int limit) {
        return mapper.inbox(userId, now, offset, limit).stream()
                .map(InvitationMapper.Row::invitation)
                .toList();
    }
}
