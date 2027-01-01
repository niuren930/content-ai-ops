package com.contentaiops.platform.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.MembershipEntity;
import com.contentaiops.platform.infrastructure.persistence.entity.UserSummaryRow;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface MembershipMapper extends BaseMapper<MembershipEntity> {
    /** 按字面子串匹配名称，通配符没有特殊含义，避免泄露成员关系。 */
    @Select(
            """
            SELECT DISTINCT audience FROM membership_audience
            WHERE workspace_id=#{workspaceId} AND strpos(lower(audience),lower(#{query})) > 0
            ORDER BY audience LIMIT #{limit}
            """)
    List<String> audienceNames(
            @Param("workspaceId") UUID workspaceId, @Param("query") String query, @Param("limit") int limit);

    /** 仅解除目标成员的单个受众关系。 */
    @Delete(
            "DELETE FROM membership_audience WHERE workspace_id=#{workspaceId} AND user_id=#{userId} AND audience=#{audience}")
    int deleteAudience(
            @Param("workspaceId") UUID workspaceId, @Param("userId") UUID userId, @Param("audience") String audience);

    /** 直接添加或接受邀请产生成员后，清除该账号的待处理邀请。 */
    @Delete("DELETE FROM workspace_invitation WHERE workspace_id=#{workspaceId} AND recipient_id=#{userId}")
    void clearInvitation(@Param("workspaceId") UUID workspaceId, @Param("userId") UUID userId);

    /** 按创建时间分页查询工作空间内有效的审核员成员，聚合角色代码与受众组并关联用户展示信息。 */
    @Select(
            """
            SELECT m.id, m.workspace_id, m.user_id, m.subject, m.role_code, m.status, m.created_at, m.lock_version, w.enabled_features,
                (SELECT string_agg(r.role_code, ',' ORDER BY r.role_code) FROM membership_role r
                 WHERE r.workspace_id = m.workspace_id AND r.user_id = m.user_id) AS role_codes,
                (SELECT string_agg(a.audience, ',' ORDER BY a.audience) FROM membership_audience a
                 WHERE a.workspace_id = m.workspace_id AND a.user_id = m.user_id) AS audience_groups,
                (SELECT string_agg(d.permission, ',' ORDER BY d.permission) FROM membership_permission_deny d
                    WHERE d.workspace_id = m.workspace_id AND d.user_id = m.user_id) AS denied_permissions,
                   (SELECT mu.unit_id FROM membership_unit mu WHERE mu.workspace_id=m.workspace_id AND mu.user_id=m.user_id) AS unit_id,
                   u.username, u.display_name
            FROM membership m JOIN user_account u ON u.id = m.user_id
            JOIN workspace w ON w.id = m.workspace_id
            WHERE m.workspace_id = #{workspaceId} AND m.status = 'ACTIVE' AND u.status = 'ACTIVE'
              AND (NOT EXISTS (SELECT 1 FROM membership_permission_deny d WHERE d.workspace_id=m.workspace_id AND d.user_id=m.user_id AND d.permission='ASSET_REVIEW')
               AND EXISTS (SELECT 1 FROM membership_role r LEFT JOIN workspace_custom_role c
                    ON c.workspace_id=r.workspace_id AND c.id=r.custom_role_id
                    WHERE r.workspace_id=m.workspace_id AND r.user_id=m.user_id
                    AND (r.role_code='REVIEWER' OR (c.enabled AND 'ASSET_REVIEW'=ANY(string_to_array(c.permissions,','))))))
            ORDER BY m.created_at, m.id LIMIT #{limit} OFFSET #{offset}
            """)
    List<MembershipEntity> reviewers(
            @Param("workspaceId") UUID workspaceId, @Param("offset") long offset, @Param("limit") int limit);

    /** 查询指定用户在工作空间内的成员关系，并补充用户展示信息。 */
    @Select(
            """
            SELECT m.id, m.workspace_id, m.user_id, m.subject, m.role_code, m.status, m.created_at, m.lock_version, w.enabled_features,
                   (SELECT string_agg(r.role_code, ',' ORDER BY r.role_code) FROM membership_role r
                    WHERE r.workspace_id = m.workspace_id AND r.user_id = m.user_id) AS role_codes,
                   (SELECT string_agg(a.audience, ',' ORDER BY a.audience) FROM membership_audience a
                    WHERE a.workspace_id = m.workspace_id AND a.user_id = m.user_id) AS audience_groups,
                   (SELECT string_agg(d.permission, ',' ORDER BY d.permission) FROM membership_permission_deny d
                    WHERE d.workspace_id = m.workspace_id AND d.user_id = m.user_id) AS denied_permissions,
                   (SELECT mu.unit_id FROM membership_unit mu WHERE mu.workspace_id=m.workspace_id AND mu.user_id=m.user_id) AS unit_id,
                   u.username, u.display_name
            FROM membership m
            JOIN workspace w ON w.id = m.workspace_id
            JOIN user_account u ON u.id = m.user_id
            WHERE m.workspace_id = #{workspaceId} AND m.user_id = #{userId} AND u.status = 'ACTIVE'
            """)
    List<MembershipEntity> selectForUser(@Param("workspaceId") UUID workspaceId, @Param("userId") UUID userId);

    /** 普通成员页沿用完整范围，冻结名单时只查有效且匹配指定受众的成员。 */
    @Select(
            """
            <script>
            SELECT m.id, m.workspace_id, m.user_id, m.subject, m.role_code, m.status, m.created_at, m.lock_version, w.enabled_features,
                   (SELECT string_agg(r.role_code, ',' ORDER BY r.role_code) FROM membership_role r
                    WHERE r.workspace_id = m.workspace_id AND r.user_id = m.user_id) AS role_codes,
                   (SELECT string_agg(a.audience, ',' ORDER BY a.audience) FROM membership_audience a
                    WHERE a.workspace_id = m.workspace_id AND a.user_id = m.user_id) AS audience_groups,
                   (SELECT string_agg(d.permission, ',' ORDER BY d.permission) FROM membership_permission_deny d
                    WHERE d.workspace_id = m.workspace_id AND d.user_id = m.user_id) AS denied_permissions,
                   (SELECT mu.unit_id FROM membership_unit mu WHERE mu.workspace_id=m.workspace_id AND mu.user_id=m.user_id) AS unit_id,
                   u.username, u.display_name
            FROM membership m
            JOIN workspace w ON w.id = m.workspace_id
            JOIN user_account u ON u.id = m.user_id
            WHERE m.workspace_id = #{workspaceId}
            <if test="audience != null">
              AND m.status='ACTIVE' AND u.status='ACTIVE' AND EXISTS (
                SELECT 1 FROM membership_audience a WHERE a.workspace_id=m.workspace_id AND a.user_id=m.user_id AND a.audience=#{audience})
            </if>
            ORDER BY m.created_at ASC, m.id ASC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<MembershipEntity> selectMembers(
            @Param("workspaceId") UUID workspaceId,
            @Param("audience") String audience,
            @Param("offset") long offset,
            @Param("limit") int limit);

    /** 仅分页有效制作或审核候选角色，保证过滤发生在 LIMIT/OFFSET 之前。 */
    @Select(
            """
            SELECT m.id, m.workspace_id, m.user_id, m.subject, m.role_code, m.status, m.created_at, m.lock_version, w.enabled_features,
                   (SELECT string_agg(r.role_code, ',' ORDER BY r.role_code) FROM membership_role r
                    WHERE r.workspace_id = m.workspace_id AND r.user_id = m.user_id) AS role_codes,
                   (SELECT string_agg(a.audience, ',' ORDER BY a.audience) FROM membership_audience a
                    WHERE a.workspace_id = m.workspace_id AND a.user_id = m.user_id) AS audience_groups,
                   (SELECT string_agg(d.permission, ',' ORDER BY d.permission) FROM membership_permission_deny d
                    WHERE d.workspace_id = m.workspace_id AND d.user_id = m.user_id) AS denied_permissions,
                   (SELECT mu.unit_id FROM membership_unit mu WHERE mu.workspace_id=m.workspace_id AND mu.user_id=m.user_id) AS unit_id,
                   u.username, u.display_name
            FROM membership m
            JOIN workspace w ON w.id = m.workspace_id
            JOIN user_account u ON u.id = m.user_id
            WHERE m.workspace_id = #{workspaceId} AND m.status = 'ACTIVE' AND u.status = 'ACTIVE'
              AND ((NOT EXISTS (SELECT 1 FROM membership_permission_deny d WHERE d.workspace_id=m.workspace_id AND d.user_id=m.user_id AND d.permission='WORK_ORDER_EXECUTE')
               AND EXISTS (SELECT 1 FROM membership_role r LEFT JOIN workspace_custom_role c
                    ON c.workspace_id=r.workspace_id AND c.id=r.custom_role_id
                    WHERE r.workspace_id=m.workspace_id AND r.user_id=m.user_id
                    AND (r.role_code='PRODUCER' OR (c.enabled AND 'WORK_ORDER_EXECUTE'=ANY(string_to_array(c.permissions,',')))))) OR (NOT EXISTS (SELECT 1 FROM membership_permission_deny d WHERE d.workspace_id=m.workspace_id AND d.user_id=m.user_id AND d.permission='WORK_ORDER_REVIEW')
               AND EXISTS (SELECT 1 FROM membership_role r LEFT JOIN workspace_custom_role c
                    ON c.workspace_id=r.workspace_id AND c.id=r.custom_role_id
                    WHERE r.workspace_id=m.workspace_id AND r.user_id=m.user_id
                    AND (r.role_code='REVIEWER' OR (c.enabled AND 'WORK_ORDER_REVIEW'=ANY(string_to_array(c.permissions,',')))))))
            ORDER BY m.created_at, m.id
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<MembershipEntity> workOrderCandidates(
            @Param("workspaceId") UUID workspaceId, @Param("offset") long offset, @Param("limit") int limit);

    /** 批量查询属于该工作空间的用户展示名称，供成员列表补充展示信息。 */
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

    /** 对工作空间行加锁（FOR NO KEY UPDATE），返回文本 ID，不存在时返回 null，用于串行化成员配置变更。 */
    // 等锁前读到的成员或角色可能已失效，清空当前会话的查询缓存，确保锁内复查访问数据库。
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    @Select("SELECT id::text FROM workspace WHERE id = #{workspaceId} FOR NO KEY UPDATE")
    String lockWorkspace(@Param("workspaceId") UUID workspaceId);

    /** 统计除指定用户外有效的 OWNER/ADMIN 成员数量，用于防止移除最后一个管理员。 */
    @Select(
            """
            SELECT count(*) FROM membership m JOIN user_account u ON u.id = m.user_id
            WHERE m.workspace_id = #{workspaceId} AND m.user_id <> #{excludedUserId}
              AND m.status = 'ACTIVE' AND u.status = 'ACTIVE'
              AND EXISTS (SELECT 1 FROM membership_role r WHERE r.workspace_id = m.workspace_id
                  AND r.user_id = m.user_id AND r.role_code IN ('OWNER', 'ADMIN'))
              AND NOT EXISTS (SELECT 1 FROM membership_permission_deny d WHERE d.workspace_id = m.workspace_id AND d.user_id = m.user_id AND d.permission = 'WORKSPACE_MANAGE_MEMBERS')
            """)
    long countOtherAdministrators(@Param("workspaceId") UUID workspaceId, @Param("excludedUserId") UUID excludedUserId);

    /** 写入成员的角色关联记录。 */
    @Insert(
            "INSERT INTO membership_role (workspace_id, user_id, role_code) VALUES (#{workspaceId}, #{userId}, #{role})")
    int insertRole(@Param("workspaceId") UUID workspaceId, @Param("userId") UUID userId, @Param("role") String role);

    /** 删除成员的全部角色关联记录，用于重建角色集合。 */
    @Delete("DELETE FROM membership_role WHERE workspace_id = #{workspaceId} AND user_id = #{userId}")
    int deleteRoles(@Param("workspaceId") UUID workspaceId, @Param("userId") UUID userId);

    /** 删除该成员的拒绝项，同一事务随后写入新集合。 */
    @Delete("DELETE FROM membership_permission_deny WHERE workspace_id = #{workspaceId} AND user_id = #{userId}")
    void deleteDenials(@Param("workspaceId") UUID workspaceId, @Param("userId") UUID userId);

    /** 保存一项明确拒绝的权限。 */
    @Insert(
            "INSERT INTO membership_permission_deny(workspace_id,user_id,permission) VALUES(#{workspaceId},#{userId},#{permission})")
    void insertDenial(
            @Param("workspaceId") UUID workspaceId,
            @Param("userId") UUID userId,
            @Param("permission") String permission);

    /** 删除成员的全部受众组关联记录，用于重建受众集合。 */
    @Delete("DELETE FROM membership_audience WHERE workspace_id = #{workspaceId} AND user_id = #{userId}")
    int deleteAudiences(@Param("workspaceId") UUID workspaceId, @Param("userId") UUID userId);

    /** 写入成员与受众组的关联记录。 */
    @Insert("INSERT INTO membership_audience (workspace_id, user_id, audience) "
            + "VALUES (#{workspaceId}, #{userId}, #{audience})")
    int insertAudience(
            @Param("workspaceId") UUID workspaceId, @Param("userId") UUID userId, @Param("audience") String audience);

    /** 以乐观锁仅递增成员配置版本号，不改动业务字段。 */
    @Update(
            """
            UPDATE membership SET lock_version = lock_version + 1
            WHERE workspace_id = #{workspaceId} AND user_id = #{userId} AND lock_version = #{expectedVersion}
            """)
    int touchConfiguration(
            @Param("workspaceId") UUID workspaceId,
            @Param("userId") UUID userId,
            @Param("expectedVersion") long expectedVersion);

    /** 以乐观锁更新成员主角色与状态并递增版本号。 */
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
