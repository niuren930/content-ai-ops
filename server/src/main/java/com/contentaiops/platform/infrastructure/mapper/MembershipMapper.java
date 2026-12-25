package com.contentaiops.platform.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.MembershipEntity;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface MembershipMapper extends BaseMapper<MembershipEntity> {
    /** 查询指定用户在工作空间内的成员关系，并补充用户展示信息。 */
    @Select(
            """
            SELECT m.id, m.workspace_id, m.user_id, m.subject, m.role_code, m.status, m.created_at,
                   u.username, u.display_name
            FROM membership m
            JOIN user_account u ON u.id = m.user_id
            WHERE m.workspace_id = #{workspaceId} AND m.user_id = #{userId}
            """)
    List<MembershipEntity> selectForUser(@Param("workspaceId") UUID workspaceId, @Param("userId") UUID userId);

    /** 按创建时间正序分页查询工作空间成员，并关联用户账户信息。 */
    @Select(
            """
            SELECT m.id, m.workspace_id, m.user_id, m.subject, m.role_code, m.status, m.created_at,
                   u.username, u.display_name
            FROM membership m
            JOIN user_account u ON u.id = m.user_id
            WHERE m.workspace_id = #{workspaceId}
            ORDER BY m.created_at ASC, m.id ASC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<MembershipEntity> selectMembers(
            @Param("workspaceId") UUID workspaceId, @Param("offset") long offset, @Param("limit") int limit);
}
