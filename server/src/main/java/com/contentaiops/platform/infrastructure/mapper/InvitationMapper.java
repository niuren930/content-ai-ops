package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.domain.workspace.MemberInvitation;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 签发记录只保存账号引用和冻结权限，不保存凭证。 */
@Mapper
public interface InvitationMapper {
    /** 名称仅用于展示，绑定和验权始终使用账号标识。 */
    String SELECT =
            """
        SELECT i.id,i.workspace_id,w.name AS workspace_name,i.recipient_id,u.username,i.issuer_id,
               i.role_codes,i.audience_groups,i.issued_at,i.expires_at
        FROM workspace_invitation i JOIN workspace w ON i.workspace_id=w.id
        JOIN user_account u ON i.recipient_id=u.id
        """;
    /** 分页采用稳定的签发顺序。 */
    String PAGE = " ORDER BY i.issued_at DESC,i.id LIMIT #{limit} OFFSET #{offset}";

    /**
     * 邀请查询投影，账号和空间名称随当前记录展示。
     * @param id 本次签发标识
     * @param workspaceId 目标空间标识
     * @param workspaceName 受邀者核对的空间名称
     * @param recipientId 唯一可接受邀请的账号标识
     * @param username 受邀账号的登录名
     * @param issuerId 接受时须复核权限的签发人标识
     * @param roleCodes 逗号分隔的角色代码
     * @param audienceGroups 逗号分隔的受众组，空串表示未分配
     * @param issuedAt 签发时刻
     * @param expiresAt 失效时刻
     */
    record Row(
            UUID id,
            UUID workspaceId,
            String workspaceName,
            UUID recipientId,
            String username,
            UUID issuerId,
            String roleCodes,
            String audienceGroups,
            OffsetDateTime issuedAt,
            OffsetDateTime expiresAt) {
        /** 数据库只接受已知角色，空受众不产生授权。 */
        public MemberInvitation invitation(List<com.contentaiops.platform.domain.workspace.CustomRole> catalog) {
            return new MemberInvitation(
                    id,
                    workspaceId,
                    workspaceName,
                    recipientId,
                    username,
                    issuerId,
                    Arrays.stream(roleCodes.split(","))
                            .map(code -> WorkspaceRole.resolve(code, catalog).orElseThrow())
                            .collect(Collectors.toUnmodifiableSet()),
                    audienceGroups.isEmpty() ? Set.of() : Set.of(audienceGroups.split(",")),
                    issuedAt,
                    expiresAt);
        }
    }
    /** 唯一约束防止同一空间对同一账号并发签发。 */
    @Insert(
            """
        INSERT INTO workspace_invitation(id,workspace_id,recipient_id,issuer_id,role_codes,audience_groups,issued_at,expires_at)
        VALUES (#{i.id},#{i.workspaceId},#{i.recipientId},#{i.issuerId},#{roles},#{groups},#{i.issuedAt},#{i.expiresAt})
        """)
    void insert(@Param("i") MemberInvitation invitation, @Param("roles") String roles, @Param("groups") String groups);

    /** 查询本空间特定邀请。 */
    @Select(SELECT + "WHERE i.workspace_id=#{workspaceId} AND i.id=#{id}")
    Row find(@Param("workspaceId") UUID workspaceId, @Param("id") UUID id);

    /** 签发时检查待处理记录。 */
    @Select(
            "SELECT EXISTS(SELECT 1 FROM workspace_invitation WHERE workspace_id=#{workspaceId} AND recipient_id=#{userId})")
    boolean exists(@Param("workspaceId") UUID workspaceId, @Param("userId") UUID userId);

    /** 清除旧签发记录。 */
    @Delete("DELETE FROM workspace_invitation WHERE workspace_id=#{workspaceId} AND id=#{id}")
    void remove(@Param("workspaceId") UUID workspaceId, @Param("id") UUID id);

    /** 查看空间全部待处理邀请。 */
    @Select(SELECT + "WHERE i.workspace_id=#{workspaceId}" + PAGE)
    List<Row> list(@Param("workspaceId") UUID workspaceId, @Param("offset") long offset, @Param("limit") int limit);

    /** 限定实际登录账号及有效期。 */
    @Select(SELECT + "WHERE i.recipient_id=#{userId} AND i.expires_at>#{now}" + PAGE)
    List<Row> inbox(
            @Param("userId") UUID userId,
            @Param("now") OffsetDateTime now,
            @Param("offset") long offset,
            @Param("limit") int limit);
}
