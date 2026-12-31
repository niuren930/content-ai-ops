package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.domain.workspace.CustomRole;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.stream.Collectors;
import org.apache.ibatis.annotations.*;

/** 角色查询与修改必须同时约束空间，权限使用稳定的枚举代码保存。 */
@Mapper
public interface CustomRoleMapper {
    /**
     * 持久化快照。
     * @param workspaceId 空间标识
     * @param id 角色标识
     * @param name 角色名
     * @param description 职责
     * @param dataScope 授权范围
     * @param permissions 逗号分隔的权限代码
     * @param enabled 是否生效
     * @param lockVersion 乐观锁版本
     * @param updatedAt 最近修改时间
     */
    record Row(
            UUID workspaceId,
            UUID id,
            String name,
            String description,
            String dataScope,
            String permissions,
            boolean enabled,
            long lockVersion,
            OffsetDateTime updatedAt) {
        /** 未知权限不得静默转换成其他授权。 */
        public CustomRole domain() {
            return new CustomRole(
                    workspaceId,
                    id,
                    name,
                    description,
                    CustomRole.Scope.valueOf(dataScope),
                    Arrays.stream(permissions.split(","))
                            .map(WorkspacePermission::valueOf)
                            .collect(Collectors.toUnmodifiableSet()),
                    enabled,
                    lockVersion,
                    updatedAt);
        }
    }

    /** 返回当前空间完整的自定义角色目录，包括仍有关联的停用项。 */
    @Select(
            "SELECT workspace_id,id,name,description,data_scope,permissions,enabled,lock_version,updated_at FROM workspace_custom_role WHERE workspace_id=#{ws} ORDER BY name,id")
    List<Row> list(@Param("ws") UUID ws);

    /** 角色标识由应用层生成。 */
    @Insert(
            """
       INSERT INTO workspace_custom_role(workspace_id,id,name,description,data_scope,permissions,enabled,lock_version,updated_at)
       VALUES(#{r.workspaceId},#{r.id},#{r.name},#{r.description},#{r.scope},#{permissions},#{r.enabled},0,#{r.updatedAt})
       """)
    void insert(@Param("r") CustomRole role, @Param("permissions") String permissions);

    /** 只允许覆盖读到的版本，防止多个管理员相互覆盖。 */
    @Update(
            """
       UPDATE workspace_custom_role SET name=#{r.name},description=#{r.description},data_scope=#{r.scope},
       permissions=#{permissions},enabled=#{r.enabled},lock_version=lock_version+1,updated_at=#{r.updatedAt}
       WHERE workspace_id=#{r.workspaceId} AND id=#{r.id} AND lock_version=#{version}
       """)
    int update(@Param("r") CustomRole role, @Param("permissions") String permissions, @Param("version") long version);

    /** 成员配置快照随关联角色变更一起过期。 */
    @Update(
            """
       UPDATE membership m SET lock_version=m.lock_version+1
       WHERE m.workspace_id=#{ws} AND EXISTS (SELECT 1 FROM membership_role r WHERE r.workspace_id=m.workspace_id
       AND r.user_id=m.user_id AND r.custom_role_id=#{id})
       """)
    void expireMembers(@Param("ws") UUID ws, @Param("id") UUID id);

    /** 成员或邀请仍引用时拒绝删除，不能使分配关系悬空。 */
    @Delete(
            """
       DELETE FROM workspace_custom_role c WHERE c.workspace_id=#{ws} AND c.id=#{id} AND c.lock_version=#{version}
       AND NOT EXISTS (SELECT 1 FROM membership_role r WHERE r.workspace_id=c.workspace_id AND r.custom_role_id=c.id)
       AND NOT EXISTS (SELECT 1 FROM workspace_invitation i WHERE i.workspace_id=c.workspace_id
           AND ('R_' || c.id::text) = ANY(string_to_array(i.role_codes,',')))
       """)
    int delete(@Param("ws") UUID workspace, @Param("id") UUID id, @Param("version") long version);
}
