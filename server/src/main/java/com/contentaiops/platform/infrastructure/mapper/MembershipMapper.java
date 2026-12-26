package com.contentaiops.platform.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.MembershipEntity;
import com.contentaiops.platform.infrastructure.persistence.entity.UserSummaryRow;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface MembershipMapper extends BaseMapper<MembershipEntity> {
    @Select(
            """
            SELECT m.id, m.workspace_id, m.user_id, m.subject, m.role_code, m.status, m.created_at, m.lock_version,
                (SELECT string_agg(r.role_code, ',' ORDER BY r.role_code) FROM membership_role r
                 WHERE r.workspace_id = m.workspace_id AND r.user_id = m.user_id) AS role_codes,
                (SELECT string_agg(a.audience, ',' ORDER BY a.audience) FROM membership_audience a
                 WHERE a.workspace_id = m.workspace_id AND a.user_id = m.user_id) AS audience_groups,
                u.username, u.display_name
            FROM membership m JOIN user_account u ON u.id = m.user_id
            WHERE m.workspace_id = #{workspaceId} AND m.status = 'ACTIVE' AND u.status = 'ACTIVE'
              AND EXISTS (SELECT 1 FROM membership_role r WHERE r.workspace_id = m.workspace_id AND r.user_id = m.user_id AND r.role_code = 'REVIEWER')
            ORDER BY m.created_at, m.id LIMIT #{limit} OFFSET #{offset}
            """)
    List<MembershipEntity> reviewers(
            @Param("workspaceId") UUID workspaceId, @Param("offset") long offset, @Param("limit") int limit);

    /** 查询指定用户在工作空间内的成员关系，并补充用户展示信息。 */
    @Select(
            """
            SELECT m.id, m.workspace_id, m.user_id, m.subject, m.role_code, m.status, m.created_at, m.lock_version,
                   (SELECT string_agg(r.role_code, ',' ORDER BY r.role_code) FROM membership_role r
                    WHERE r.workspace_id = m.workspace_id AND r.user_id = m.user_id) AS role_codes,
                   (SELECT string_agg(a.audience, ',' ORDER BY a.audience) FROM membership_audience a
                    WHERE a.workspace_id = m.workspace_id AND a.user_id = m.user_id) AS audience_groups,
                   u.username, u.display_name
            FROM membership m
            JOIN user_account u ON u.id = m.user_id
            WHERE m.workspace_id = #{workspaceId} AND m.user_id = #{userId} AND u.status = 'ACTIVE'
            """)
    List<MembershipEntity> selectForUser(@Param("workspaceId") UUID workspaceId, @Param("userId") UUID userId);

    /** 按创建时间正序分页查询工作空间成员，并关联用户账户信息。 */
    @Select(
            """
            SELECT m.id, m.workspace_id, m.user_id, m.subject, m.role_code, m.status, m.created_at, m.lock_version,
                   (SELECT string_agg(r.role_code, ',' ORDER BY r.role_code) FROM membership_role r
                    WHERE r.workspace_id = m.workspace_id AND r.user_id = m.user_id) AS role_codes,
                   (SELECT string_agg(a.audience, ',' ORDER BY a.audience) FROM membership_audience a
                    WHERE a.workspace_id = m.workspace_id AND a.user_id = m.user_id) AS audience_groups,
                   u.username, u.display_name
            FROM membership m
            JOIN user_account u ON u.id = m.user_id
            WHERE m.workspace_id = #{workspaceId}
            ORDER BY m.created_at ASC, m.id ASC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<MembershipEntity> selectMembers(
            @Param("workspaceId") UUID workspaceId, @Param("offset") long offset, @Param("limit") int limit);

    /** 仅分页有效制作或审核候选角色，保证过滤发生在 LIMIT/OFFSET 之前。 */
    @Select(
            """
            SELECT m.id, m.workspace_id, m.user_id, m.subject, m.role_code, m.status, m.created_at, m.lock_version,
                   (SELECT string_agg(r.role_code, ',' ORDER BY r.role_code) FROM membership_role r
                    WHERE r.workspace_id = m.workspace_id AND r.user_id = m.user_id) AS role_codes,
                   (SELECT string_agg(a.audience, ',' ORDER BY a.audience) FROM membership_audience a
                    WHERE a.workspace_id = m.workspace_id AND a.user_id = m.user_id) AS audience_groups,
                   u.username, u.display_name
            FROM membership m
            JOIN user_account u ON u.id = m.user_id
            WHERE m.workspace_id = #{workspaceId} AND m.status = 'ACTIVE' AND u.status = 'ACTIVE'
              AND EXISTS (SELECT 1 FROM membership_role r
                WHERE r.workspace_id = m.workspace_id AND r.user_id = m.user_id
                  AND r.role_code IN ('PRODUCER','REVIEWER'))
            ORDER BY m.created_at, m.id
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<MembershipEntity> workOrderCandidates(
            @Param("workspaceId") UUID workspaceId, @Param("offset") long offset, @Param("limit") int limit);

    @Select(
            """
            <script>
            SELECT u.id, u.display_name
            FROM user_account u
            JOIN membership m ON m.user_id = u.id AND m.workspace_id = #{workspaceId}
            WHERE u.id IN
              <foreach collection="userIds" item="userId" open="(" separator="," close=")">
                #{userId}
              </foreach>
            </script>
            """)
    List<UserSummaryRow> userDisplayNames(
            @Param("workspaceId") UUID workspaceId, @Param("userIds") java.util.Collection<UUID> userIds);

    @Select("SELECT id::text FROM workspace WHERE id = #{workspaceId} FOR NO KEY UPDATE")
    String lockWorkspace(@Param("workspaceId") UUID workspaceId);

    @Select(
            """
            SELECT count(*) FROM membership m JOIN user_account u ON u.id = m.user_id
            WHERE m.workspace_id = #{workspaceId} AND m.user_id <> #{excludedUserId}
              AND m.status = 'ACTIVE' AND u.status = 'ACTIVE'
              AND EXISTS (SELECT 1 FROM membership_role r WHERE r.workspace_id = m.workspace_id
                  AND r.user_id = m.user_id AND r.role_code IN ('OWNER', 'ADMIN'))
            """)
    long countOtherAdministrators(@Param("workspaceId") UUID workspaceId, @Param("excludedUserId") UUID excludedUserId);

    @Insert(
            "INSERT INTO membership_role (workspace_id, user_id, role_code) VALUES (#{workspaceId}, #{userId}, #{role})")
    int insertRole(@Param("workspaceId") UUID workspaceId, @Param("userId") UUID userId, @Param("role") String role);

    @Delete("DELETE FROM membership_role WHERE workspace_id = #{workspaceId} AND user_id = #{userId}")
    int deleteRoles(@Param("workspaceId") UUID workspaceId, @Param("userId") UUID userId);

    @Delete("DELETE FROM membership_audience WHERE workspace_id = #{workspaceId} AND user_id = #{userId}")
    int deleteAudiences(@Param("workspaceId") UUID workspaceId, @Param("userId") UUID userId);

    @Insert("INSERT INTO membership_audience (workspace_id, user_id, audience) "
            + "VALUES (#{workspaceId}, #{userId}, #{audience})")
    int insertAudience(
            @Param("workspaceId") UUID workspaceId, @Param("userId") UUID userId, @Param("audience") String audience);

    @Update(
            """
            UPDATE membership SET lock_version = lock_version + 1
            WHERE workspace_id = #{workspaceId} AND user_id = #{userId} AND lock_version = #{expectedVersion}
            """)
    int touchConfiguration(
            @Param("workspaceId") UUID workspaceId,
            @Param("userId") UUID userId,
            @Param("expectedVersion") long expectedVersion);

    @Update(
            """
            UPDATE membership SET role_code = #{role}, status = #{status}, lock_version = lock_version + 1
            WHERE workspace_id = #{workspaceId} AND user_id = #{userId} AND lock_version = #{expectedVersion}
            """)
    int updateConfiguration(
            @Param("workspaceId") UUID workspaceId,
            @Param("userId") UUID userId,
            @Param("role") String role,
            @Param("status") String status,
            @Param("expectedVersion") long expectedVersion);
}
