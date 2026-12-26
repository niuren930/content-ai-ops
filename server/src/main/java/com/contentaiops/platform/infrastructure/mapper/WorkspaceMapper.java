package com.contentaiops.platform.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.WorkspaceEntity;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface WorkspaceMapper extends BaseMapper<WorkspaceEntity> {
    /** 按工作空间 ID 获取行级更新锁（FOR UPDATE），返回锁定行的文本 ID，不存在时返回 null，用于串行化成员资格等变更。 */
    @Select("SELECT id::text FROM workspace WHERE id = #{workspaceId} FOR UPDATE")
    String lockQualification(@Param("workspaceId") UUID workspaceId);

    /** 分页查询用户当前有效参与的工作空间。 */
    @Select(
            """
            SELECT w.id, w.name, w.timezone, w.created_at, w.created_by, w.updated_at, w.updated_by, w.lock_version
            FROM workspace w
            JOIN membership m ON m.workspace_id = w.id
            WHERE m.user_id = #{userId} AND m.status = 'ACTIVE'
            ORDER BY w.created_at DESC, w.id DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<WorkspaceEntity> selectForUser(
            @Param("userId") UUID userId, @Param("offset") long offset, @Param("limit") int limit);
}
