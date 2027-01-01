package com.contentaiops.platform.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.contentaiops.platform.domain.workspace.WorkspaceUnit;
import com.contentaiops.platform.infrastructure.persistence.entity.WorkspaceEntity;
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
public interface WorkspaceMapper extends BaseMapper<WorkspaceEntity> {
    /** 按标识稳定分页，名称变更不影响列表顺序。 */
    @Select(
            "SELECT workspace_id,id,name,enabled,lock_version FROM workspace_unit WHERE workspace_id=#{ws} ORDER BY id LIMIT #{limit} OFFSET #{offset}")
    List<WorkspaceUnit> units(@Param("ws") UUID ws, @Param("offset") long offset, @Param("limit") int limit);
    /** 复合主键限定空间，其他空间标识不可见。 */
    @Select(
            "SELECT workspace_id,id,name,enabled,lock_version FROM workspace_unit WHERE workspace_id=#{ws} AND id=#{id}")
    WorkspaceUnit unit(@Param("ws") UUID ws, @Param("id") UUID id);
    /** 检查任何仍有归属的成员。 */
    @Select("SELECT EXISTS (SELECT 1 FROM membership_unit WHERE workspace_id=#{ws} AND unit_id=#{id})")
    boolean hasUnitMembers(@Param("ws") UUID ws, @Param("id") UUID id);
    /** 按空间内唯一名称新增单位。 */
    @Insert(
            "INSERT INTO workspace_unit(workspace_id,id,name,enabled,lock_version) VALUES(#{workspaceId},#{id},#{name},#{enabled},0)")
    void insertUnit(WorkspaceUnit unit);
    /** 修改单位的显示名和状态，历史快照不更新。 */
    @Update(
            "UPDATE workspace_unit SET name=#{name},enabled=#{enabled},lock_version=#{lockVersion} WHERE workspace_id=#{workspaceId} AND id=#{id} AND lock_version=#{lockVersion}-1")
    int updateUnit(WorkspaceUnit unit);
    /** 唯一归属由复合主键兜底。 */
    @Insert("INSERT INTO membership_unit(workspace_id,unit_id,user_id) VALUES(#{ws},#{unit},#{user})")
    int assignUnit(@Param("ws") UUID ws, @Param("unit") UUID unit, @Param("user") UUID user);
    /** 不能移除其他空间或其他单位中的成员。 */
    @Delete("DELETE FROM membership_unit WHERE workspace_id=#{ws} AND unit_id=#{unit} AND user_id=#{user}")
    int removeUnit(@Param("ws") UUID ws, @Param("unit") UUID unit, @Param("user") UUID user);
    /** 按稳定编码取空间最新一版，停用项仍需返回以便恢复。 */
    @Select(
            "SELECT DISTINCT ON (type_code) definition::text FROM content_type_revision WHERE workspace_id=#{ws} ORDER BY type_code, revision DESC")
    List<String> contentTypes(@Param("ws") UUID workspaceId);

    /** 只读取当前空间和当前类型的最后一次配置。 */
    @Select(
            "SELECT definition::text FROM content_type_revision WHERE workspace_id=#{ws} AND type_code=#{code} ORDER BY revision DESC LIMIT 1")
    String contentType(@Param("ws") UUID workspaceId, @Param("code") String code);

    /** 在空间资格锁内追加修订，复合主键兜底禁止并发覆盖。 */
    @Insert(
            "INSERT INTO content_type_revision(workspace_id,type_code,revision,definition,created_by,created_at) VALUES(#{ws},#{code},#{revision},CAST(#{definition} AS jsonb),#{actor},now())")
    void appendContentType(
            @Param("ws") UUID workspaceId,
            @Param("code") String code,
            @Param("revision") int revision,
            @Param("definition") String definition,
            @Param("actor") UUID actor);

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
