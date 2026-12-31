package com.contentaiops.platform.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.WorkspaceEntity;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface WorkspaceMapper extends BaseMapper<WorkspaceEntity> {
    /** 资格变更使用 FOR NO KEY UPDATE 串行化，允许独立拒绝审计取得外键键共享锁，避免请求等待自身事务。 */
    // 等锁前读到的成员或角色可能已失效，清空当前会话的查询缓存，确保锁内复查访问数据库。
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    @Select("SELECT id::text FROM workspace WHERE id = #{workspaceId} FOR NO KEY UPDATE")
    String lockQualification(@Param("workspaceId") UUID workspaceId);

    /** 仅在版本匹配时替换模块组合，保留业务数据及个人权限。 */
    @Update(
            """
        UPDATE workspace SET workspace_mode = #{mode}, enabled_features = #{features},
            updated_at = CURRENT_TIMESTAMP, updated_by = #{actor}, lock_version = lock_version + 1
        WHERE id = #{workspaceId} AND lock_version = #{version}
        """)
    int updateFeatures(
            @Param("workspaceId") UUID workspaceId,
            @Param("mode") String mode,
            @Param("features") String features,
            @Param("actor") String actor,
            @Param("version") long version);

    /** 分页查询用户当前有效参与的工作空间。 */
    @Select(
            """
            SELECT w.id, w.name, w.timezone, w.workspace_mode, w.template_code, w.enabled_features, w.created_at, w.created_by, w.updated_at, w.updated_by, w.lock_version
            FROM workspace w
            JOIN membership m ON m.workspace_id = w.id
            WHERE m.user_id = #{userId} AND m.status = 'ACTIVE'
            ORDER BY w.created_at DESC, w.id DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<WorkspaceEntity> selectForUser(
            @Param("userId") UUID userId, @Param("offset") long offset, @Param("limit") int limit);
}
