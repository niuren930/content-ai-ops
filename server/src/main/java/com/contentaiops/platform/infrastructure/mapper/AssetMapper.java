package com.contentaiops.platform.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.AssetEntity;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface AssetMapper extends BaseMapper<AssetEntity> {
    /** 按工作空间分页查询资产，使用创建时间和 ID 保证结果顺序稳定。 */
    @Select(
            """
            SELECT id, workspace_id, title, status, created_at, created_by, updated_at, updated_by, lock_version
            FROM asset
            WHERE workspace_id = #{workspaceId}
            ORDER BY created_at DESC, id DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<AssetEntity> selectPageByWorkspace(
            @Param("workspaceId") UUID workspaceId, @Param("offset") long offset, @Param("limit") int limit);

    /** 仅当资产属于指定工作空间且版本号匹配时更新，并原子递增版本号。 */
    @Update(
            """
            UPDATE asset
            SET title = #{title},
                status = #{status},
                updated_at = #{updatedAt},
                lock_version = lock_version + 1
            WHERE id = #{id}
              AND workspace_id = #{workspaceId}
              AND lock_version = #{lockVersion}
            """)
    int updateWithVersion(
            @Param("id") UUID id,
            @Param("workspaceId") UUID workspaceId,
            @Param("title") String title,
            @Param("status") String status,
            @Param("updatedAt") OffsetDateTime updatedAt,
            @Param("lockVersion") long lockVersion);
}
