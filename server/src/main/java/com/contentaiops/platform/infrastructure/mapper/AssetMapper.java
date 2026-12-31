package com.contentaiops.platform.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.contentaiops.platform.domain.asset.AssetFolder;
import com.contentaiops.platform.infrastructure.persistence.entity.AssetEntity;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface AssetMapper extends BaseMapper<AssetEntity> {
    String OWNED = "a.created_by = CAST(#{actorId} AS text)";
    String HIDE_STAGING = "NOT EXISTS (SELECT 1 FROM work_order wo WHERE wo.workspace_id = a.workspace_id"
            + " AND wo.staging_asset_id = a.id"
            + " AND NOT (wo.path IN ('CREATE','SOURCE') AND wo.status = 'PUBLISHED'))";
    String VISIBLE = "(" + OWNED
            + " OR EXISTS (SELECT 1 FROM asset_file af WHERE af.workspace_id = a.workspace_id AND af.asset_id = a.id AND af.created_by = CAST(#{actorId} AS text))"
            + " OR EXISTS (SELECT 1 FROM asset_version v WHERE v.workspace_id = a.workspace_id AND v.asset_id = a.id AND (v.created_by = #{actorId} OR v.reviewer_id = #{actorId})))";

    /** 列出个人文件夹，名称没有成员间的可见性。 */
    @Select(
            "SELECT id,name,lock_version FROM asset_folder WHERE workspace_id=#{ws} AND owner_id=#{owner} ORDER BY lower(name),id")
    List<AssetFolder> folders(@Param("ws") UUID ws, @Param("owner") UUID owner);

    /** 写入目录前锁定目标文件夹，跨空间和跨账号均视为不存在。 */
    @Select(
            "<script>SELECT id,name,lock_version FROM asset_folder WHERE workspace_id=#{ws} AND owner_id=#{owner} AND id=#{id} <if test='lock'>FOR UPDATE</if></script>")
    AssetFolder folder(
            @Param("ws") UUID ws, @Param("owner") UUID owner, @Param("id") UUID id, @Param("lock") boolean lock);

    /** 创建全新的个人文件夹。 */
    @Insert(
            "INSERT INTO asset_folder(workspace_id,owner_id,id,name,lock_version) VALUES(#{ws},#{owner},#{f.id},#{f.name},0)")
    int createFolder(@Param("ws") UUID ws, @Param("owner") UUID owner, @Param("f") AssetFolder folder);

    /** 按版本改名，不改变资产的版本和更新时间。 */
    @Update(
            "UPDATE asset_folder SET name=#{f.name}, lock_version=#{f.lockVersion} WHERE workspace_id=#{ws} AND owner_id=#{owner} AND id=#{f.id} AND lock_version=#{f.lockVersion}-1")
    int renameFolder(@Param("ws") UUID ws, @Param("owner") UUID owner, @Param("f") AssetFolder folder);

    /** 仅级联删除个人归类记录。 */
    @Delete(
            "DELETE FROM asset_folder WHERE workspace_id=#{ws} AND owner_id=#{owner} AND id=#{id} AND lock_version=#{version}")
    int deleteFolder(
            @Param("ws") UUID ws, @Param("owner") UUID owner, @Param("id") UUID id, @Param("version") long version);

    /** 可见性和暂存排除条件与资产目录保持一致。 */
    @Select("<script>SELECT count(*) FROM asset a WHERE a.workspace_id=#{ws} AND " + HIDE_STAGING
            + "<if test='actorId != null'> AND " + VISIBLE + "</if> AND a.id IN "
            + "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach></script>")
    int countVisible(@Param("ws") UUID ws, @Param("actorId") UUID actor, @Param("ids") List<UUID> ids);

    /** 每个账号对一份资产只保留一个文件夹，重复放入同一目标不会产生重复记录。 */
    @Insert(
            """
        <script>
        INSERT INTO asset_folder_item(workspace_id,owner_id,asset_id,folder_id) VALUES
        <foreach collection="ids" item="id" separator=",">(#{ws},#{owner},#{id},#{folder})</foreach>
        ON CONFLICT (workspace_id,owner_id,asset_id) DO UPDATE SET folder_id=excluded.folder_id
        </script>
        """)
    void fileAssets(
            @Param("ws") UUID ws,
            @Param("owner") UUID owner,
            @Param("folder") UUID folder,
            @Param("ids") List<UUID> ids);

    /** 解除个人归类时只处理明确选中的资产。 */
    @Delete(
            """
        <script>DELETE FROM asset_folder_item WHERE workspace_id=#{ws} AND owner_id=#{owner} AND asset_id IN
        <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach></script>
        """)
    void unfileAssets(@Param("ws") UUID ws, @Param("owner") UUID owner, @Param("ids") List<UUID> ids);

    /** 仅当资产尚未记录创建人时写入创建人标识。 */
    @Update(
            "UPDATE asset SET created_by = CAST(#{actorId} AS text) WHERE workspace_id = #{workspaceId} AND id = #{assetId} AND created_by IS NULL")
    int recordCreator(
            @Param("workspaceId") UUID workspaceId, @Param("assetId") UUID assetId, @Param("actorId") UUID actorId);

    /** 使用指定操作人覆盖资产创建人标识。 */
    @Update(
            "UPDATE asset SET created_by = CAST(#{actorId} AS text) WHERE workspace_id = #{workspaceId} AND id = #{assetId}")
    int replaceCreator(
            @Param("workspaceId") UUID workspaceId, @Param("assetId") UUID assetId, @Param("actorId") UUID actorId);

    /** 清空资产创建人标识。 */
    @Update("UPDATE asset SET created_by = NULL WHERE workspace_id = #{workspaceId} AND id = #{assetId}")
    int clearCreator(@Param("workspaceId") UUID workspaceId, @Param("assetId") UUID assetId);

    /** 判断资产是否对操作人可见：资产创建人、关联文件创建人或版本创建/审核人之一。 */
    @Select("SELECT EXISTS (SELECT 1 FROM asset a WHERE a.workspace_id = #{workspaceId} AND a.id = #{assetId} AND "
            + VISIBLE + ")")
    boolean visible(
            @Param("workspaceId") UUID workspaceId, @Param("assetId") UUID assetId, @Param("actorId") UUID actorId);

    /** 判断操作人是否为资产创建人。 */
    @Select("SELECT EXISTS (SELECT 1 FROM asset a WHERE a.workspace_id = #{workspaceId} AND a.id = #{assetId} AND "
            + OWNED + ")")
    boolean owned(
            @Param("workspaceId") UUID workspaceId, @Param("assetId") UUID assetId, @Param("actorId") UUID actorId);

    /** 判断资产是否为未发布完成制作单的暂存资产。 */
    @Select("SELECT EXISTS (SELECT 1 FROM asset a JOIN work_order wo"
            + " ON wo.workspace_id = a.workspace_id AND wo.staging_asset_id = a.id"
            + " WHERE a.workspace_id = #{workspaceId} AND a.id = #{assetId}"
            + " AND NOT (wo.path IN ('CREATE','SOURCE') AND wo.status = 'PUBLISHED'))")
    boolean staging(@Param("workspaceId") UUID workspaceId, @Param("assetId") UUID assetId);

    /** 共用授权与暂存过滤。标题按字面子串匹配，排序仅允许预定义分支，末尾按标识稳定分页。 */
    @Select(
            "<script>SELECT a.* FROM asset a WHERE a.workspace_id = #{workspaceId} AND " + HIDE_STAGING
                    + "<if test='actorId != null'> AND " + VISIBLE + "</if>"
                    + """
              <if test="personal != null">
                <if test="personal.mine"> AND a.created_by=CAST(#{personal.ownerId} AS text) </if>
                <if test="personal.folderId != null or personal.unfiled">
                  AND <if test="personal.unfiled">NOT</if> EXISTS (
                    SELECT 1 FROM asset_folder_item f
                    WHERE f.workspace_id=a.workspace_id AND f.owner_id=#{personal.ownerId} AND f.asset_id=a.id
                    <if test="personal.folderId != null"> AND f.folder_id=#{personal.folderId}</if>
                  )
                </if>
              </if>
              <if test="title != ''"> AND strpos(lower(a.title), lower(#{title})) &gt; 0 </if>
              <choose>
                <when test="publication == 'WITHDRAWN'"> AND a.status = 'WITHDRAWN' </when>
                <when test="publication == 'PENDING'"> AND a.status != 'WITHDRAWN' AND a.current_version_id IS NULL </when>
                <when test="publication == 'PUBLISHED'"> AND a.status != 'WITHDRAWN' AND a.current_version_id IS NOT NULL </when>
              </choose>
              ORDER BY
              <choose>
                <when test="sort == 'OLDEST'"> a.created_at ASC, a.id ASC </when>
                <when test="sort == 'TITLE'"> a.title ASC, a.id ASC </when>
                <otherwise> a.created_at DESC, a.id DESC </otherwise>
              </choose>
              LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<AssetEntity> search(
            @Param("workspaceId") UUID workspaceId,
            @Param("actorId") UUID actorId,
            @Param("title") String title,
            @Param("publication") String publication,
            @Param("sort") String sort,
            @Param("personal") com.contentaiops.platform.application.port.out.asset.AssetListFilter.Personal personal,
            @Param("offset") long offset,
            @Param("limit") int limit);

    /** 按文件对象查询同摘要未撤回未暂存资产，最多返回 10 条。 */
    @Select(
            """
            <script>
            SELECT DISTINCT a.id, a.workspace_id, a.title, a.status, a.current_version_id, a.created_at,
                   a.created_by, a.updated_at, a.updated_by, a.lock_version
            FROM asset a
            JOIN asset_file af ON af.workspace_id = a.workspace_id AND af.asset_id = a.id
            WHERE a.workspace_id = #{workspaceId}
              AND af.file_object_id = #{fileObjectId}
              AND a.status &lt;&gt; 'WITHDRAWN'
              AND
            """
                    + HIDE_STAGING
                    + """
              <if test="ownerId != null">AND a.created_by = CAST(#{ownerId} AS text)</if>
            ORDER BY a.created_at DESC, a.id DESC
            LIMIT 10
            </script>
            """)
    List<AssetEntity> findCandidatesByFile(
            @Param("workspaceId") UUID workspaceId,
            @Param("fileObjectId") UUID fileObjectId,
            @Param("ownerId") UUID ownerId);

    /** 按标题查询同名未撤回未暂存资产，最多返回 10 条。 */
    @Select(
            """
            <script>
            SELECT a.id, a.workspace_id, a.title, a.status, a.current_version_id, a.created_at, a.created_by,
                   a.updated_at, a.updated_by, a.lock_version
            FROM asset a
            WHERE a.workspace_id = #{workspaceId}
              AND a.title = #{title}
              AND a.status &lt;&gt; 'WITHDRAWN'
              AND
            """
                    + HIDE_STAGING
                    + """
              <if test="ownerId != null">AND a.created_by = CAST(#{ownerId} AS text)</if>
            ORDER BY a.created_at DESC, a.id DESC
            LIMIT 10
            </script>
            """)
    List<AssetEntity> findCandidatesByTitle(
            @Param("workspaceId") UUID workspaceId, @Param("title") String title, @Param("ownerId") UUID ownerId);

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
