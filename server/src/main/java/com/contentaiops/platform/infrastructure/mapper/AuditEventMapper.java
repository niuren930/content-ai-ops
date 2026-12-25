package com.contentaiops.platform.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.AuditEventEntity;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface AuditEventMapper extends BaseMapper<AuditEventEntity> {
    /** 按工作空间分页查询最近审计事件，使用创建时间和 ID 倒序保证分页稳定。 */
    @Select(
            """
            SELECT id, workspace_id, actor_user_id, subject, action, object_type, object_id,
                   outcome, request_id, trace_id, created_at
            FROM audit_event
            WHERE workspace_id = #{workspaceId}
            ORDER BY created_at DESC, id DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<AuditEventEntity> selectRecentByWorkspace(
            @Param("workspaceId") UUID workspaceId, @Param("offset") long offset, @Param("limit") int limit);
}
