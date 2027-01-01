package com.contentaiops.platform.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.domain.asset.AssetFolder;
import com.contentaiops.platform.domain.asset.TeamFolder;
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

    /** 目录名称与受众在应用层按当前成员裁剪。 */
    @Select(
            "SELECT id,parent_id,name,audience,lock_version FROM team_folder WHERE workspace_id=#{ws} ORDER BY lower(name),id")
    List<TeamFolder> teamFolders(@Param("ws") UUID ws);

    /** 同级名称由数据库保证唯一。 */
    @Insert(
            "INSERT INTO team_folder(workspace_id,id,parent_id,name,audience) VALUES(#{ws},#{f.id},#{f.parentId},#{f.name},#{f.audience})")
    int createTeam(@Param("ws") UUID ws, @Param("f") TeamFolder folder);

    /** 不允许在修改名称时改变父子层级。 */
    @Update(
            "UPDATE team_folder SET name=#{f.name},audience=#{f.audience},lock_version=#{f.lockVersion} WHERE workspace_id=#{ws} AND id=#{f.id} AND lock_version=#{f.lockVersion}-1")
    int editTeam(@Param("ws") UUID ws, @Param("f") TeamFolder folder);

    /** 只解除目录归类，子目录存在时不允许删除。 */
    @Delete(
            "DELETE FROM team_folder WHERE workspace_id=#{ws} AND id=#{id} AND lock_version=#{version} AND NOT EXISTS (SELECT 1 FROM team_folder WHERE workspace_id=#{ws} AND parent_id=#{id})")
    int deleteTeam(@Param("ws") UUID ws, @Param("id") UUID id, @Param("version") long version);

    /** 所有批量操作使用参数绑定。 */
    String IDS = "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach>";

    /** 稳定锁顺序防止多人交叉整理时覆盖未复查的原始归类。 */
    @Select(
            "<script>SELECT a.id FROM asset a WHERE a.workspace_id=#{ws} AND " + HIDE_STAGING + " AND a.id IN " + IDS
                    + "<if test='author != null'> AND a.created_by=CAST(#{author} AS text)</if> ORDER BY a.id FOR NO KEY UPDATE</script>")
    List<UUID> lockWritable(@Param("ws") UUID ws, @Param("author") UUID author, @Param("ids") List<UUID> ids);

    /** 只查选中资产当前所在的团队目录。 */
    @Select("<script>SELECT DISTINCT folder_id FROM team_folder_item WHERE workspace_id=#{ws} AND asset_id IN " + IDS
            + "</script>")
    List<UUID> placements(@Param("ws") UUID ws, @Param("ids") List<UUID> ids);

    /** 身份、资产、源目录与目标目录都已由应用层检查。 */
    @Insert(
            "<script>INSERT INTO team_folder_item(workspace_id,asset_id,folder_id) VALUES <foreach collection='ids' item='id' separator=','>(#{ws},#{id},#{folder})</foreach> ON CONFLICT(workspace_id,asset_id) DO UPDATE SET folder_id=excluded.folder_id</script>")
    void place(@Param("ws") UUID ws, @Param("folder") UUID folder, @Param("ids") List<UUID> ids);

    /** 批量移出不触碰个人归类。 */
    @Delete("<script>DELETE FROM team_folder_item WHERE workspace_id=#{ws} AND asset_id IN " + IDS + "</script>")
    void unplace(@Param("ws") UUID ws, @Param("ids") List<UUID> ids);

    /** 按页读取当前用户的收藏和空间内的标签，避免按行发请求。 */
    @Select("<script>SELECT a.id AS asset_id,COALESCE(b.favorite,false) AS favorite,t.label FROM asset a "
            + "LEFT JOIN asset_bookmark b ON b.workspace_id=a.workspace_id AND b.asset_id=a.id AND b.owner_id=#{owner} "
            + "LEFT JOIN asset_label t ON t.workspace_id=a.workspace_id AND t.asset_id=a.id "
            + "WHERE a.workspace_id=#{ws} AND a.id IN " + IDS + " ORDER BY a.id,t.label</script>")
    List<AssetRepository.Mark> marks(@Param("ws") UUID ws, @Param("owner") UUID owner, @Param("ids") List<UUID> ids);

    /** 只更新收藏标记，保留原访问时间。 */
    @Insert(
            "INSERT INTO asset_bookmark(workspace_id,owner_id,asset_id,favorite) VALUES(#{ws},#{owner},#{asset},#{favorite}) ON CONFLICT(workspace_id,owner_id,asset_id) DO UPDATE SET favorite=excluded.favorite")
    void favorite(
            @Param("ws") UUID ws,
            @Param("owner") UUID owner,
            @Param("asset") UUID asset,
            @Param("favorite") boolean favorite);

    /** 访问时间由服务端生成。 */
    @Insert(
            "INSERT INTO asset_bookmark(workspace_id,owner_id,asset_id,visited_at) VALUES(#{ws},#{owner},#{asset},clock_timestamp()) ON CONFLICT(workspace_id,owner_id,asset_id) DO UPDATE SET visited_at=clock_timestamp()")
    void visit(@Param("ws") UUID ws, @Param("owner") UUID owner, @Param("asset") UUID asset);

    /** 添加同名标签多次仍只保留一条。 */
    @Insert(
            "<script>INSERT INTO asset_label(workspace_id,asset_id,label) VALUES <foreach collection='ids' item='id' separator=','>(#{ws},#{id},#{label})</foreach> ON CONFLICT DO NOTHING</script>")
    void addLabel(@Param("ws") UUID ws, @Param("ids") List<UUID> ids, @Param("label") String label);

    /** 仅移除明确指定的标签。 */
    @Delete("<script>DELETE FROM asset_label WHERE workspace_id=#{ws} AND label=#{label} AND asset_id IN " + IDS
            + "</script>")
    void removeLabel(@Param("ws") UUID ws, @Param("ids") List<UUID> ids, @Param("label") String label);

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

    /** 附件按空间匹配，扩展名和文件名都只在用户可见的同一份附件上判断。 */
    String VISIBLE_FILES =
            " FROM asset_file af JOIN file_object fo ON fo.workspace_id=af.workspace_id AND fo.id=af.file_object_id WHERE af.workspace_id=#{workspaceId} "
                    + "<if test='library.restrictedFiles'> AND " + AssetFileMapper.FILE_VISIBLE + " </if>";

    /** 当前正式版业务字段另按版本可见范围复核，禁止通过资产可见性推断其他人版本的字段。 */
    String TITLE_OR_LABEL =
            """
            strpos(lower(a.title),lower(#{library.keyword})) &gt; 0
            OR EXISTS (SELECT 1 FROM asset_version v
                CROSS JOIN LATERAL jsonb_each_text(nullif(v.content->'businessFields','null'::jsonb)) field
                WHERE v.workspace_id=a.workspace_id AND v.asset_id=a.id AND v.id=a.current_version_id
                  AND v.status='PUBLISHED' AND a.status!='WITHDRAWN'
                  AND (v.content #>> '{typeRule,industry,module}' IS NULL OR (jsonb_exists(v.content #> '{typeRule,industry,searchable}',field.key)
                    AND (SELECT enabled FROM industry_binding b WHERE b.workspace_id=v.workspace_id
                      AND b.module=v.content #>> '{typeRule,industry,module}' ORDER BY epoch DESC LIMIT 1)))
                  <if test="actorId != null and broad != true">AND (v.created_by=#{actorId} OR v.reviewer_id=#{actorId})</if>
                  AND (strpos(lower(field.key),lower(#{library.keyword})) &gt; 0
                    OR strpos(lower(field.value),lower(#{library.keyword})) &gt; 0))
            OR a.id IN (SELECT t.asset_id FROM asset_label t WHERE t.workspace_id=#{workspaceId}
                  <if test="library.label != ''">AND t.asset_id=a.id</if>
                  AND strpos(lower(t.label),lower(#{library.keyword})) &gt; 0)
            """;

    /** 共用授权与暂存过滤。标题按字面子串匹配，排序仅允许预定义分支，末尾按标识稳定分页。 */
    @Select(
            "<script>SELECT a.* FROM asset a "
                    + "<if test='library != null and library.view != null'> LEFT JOIN asset_bookmark b ON b.workspace_id=a.workspace_id AND b.asset_id=a.id AND b.owner_id=#{personal.ownerId} </if>"
                    + """
              <if test="library != null and library.extension != ''">
                JOIN (SELECT af.asset_id
                  <if test="library.files and library.keyword != ''">
                    , bool_or(strpos(lower(fo.original_name),lower(#{library.keyword})) &gt; 0) AS matches_name
                  </if>
                """
                    + VISIBLE_FILES
                    + """
                  AND lower(right(fo.original_name,length(#{library.extension})+1)) = concat('.',lower(#{library.extension}))
                  GROUP BY af.asset_id
                ) matching_files ON matching_files.asset_id=a.id
              </if>
              """
                    + "WHERE a.workspace_id = #{workspaceId} AND " + HIDE_STAGING
                    + "<if test='actorId != null and broad != true'> AND " + VISIBLE + "</if>"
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
              <if test="library != null">
                <if test="library.teamFolderId != null">
                  AND EXISTS (SELECT 1 FROM team_folder_item ti JOIN team_folder tf ON tf.workspace_id=ti.workspace_id AND tf.id=ti.folder_id
                    WHERE ti.workspace_id=a.workspace_id AND ti.asset_id=a.id
                    AND (tf.id=#{library.teamFolderId} OR tf.parent_id=#{library.teamFolderId}))
                </if>
                <if test="library.view != null">
                  AND b.asset_id IS NOT NULL
                  <choose><when test="library.recent">AND b.visited_at IS NOT NULL</when><otherwise>AND b.favorite</otherwise></choose>
                </if>
                <if test="library.label != ''">
                  AND EXISTS (SELECT 1 FROM asset_label t WHERE t.workspace_id=a.workspace_id AND t.asset_id=a.id AND t.label=#{library.label})
                </if>
                <if test="library.extension != ''">AND a.status != 'WITHDRAWN'</if>
                <if test="library.keyword != ''">
                  AND (
                    <if test="library.files and library.extension != ''">matching_files.matches_name OR</if>
                  """
                    + TITLE_OR_LABEL
                    + """
                    <if test="library.files and library.extension == ''">
                      OR (a.status != 'WITHDRAWN' AND a.id IN (SELECT af.asset_id
                    """
                    + VISIBLE_FILES
                    + """
                        AND strpos(lower(fo.original_name),lower(#{library.keyword})) &gt; 0))
                    </if>)
                </if>
              </if>
              <if test="title != ''"> AND strpos(lower(a.title), lower(#{title})) &gt; 0 </if>
              <choose>
                <when test="publication == 'WITHDRAWN'"> AND a.status = 'WITHDRAWN' </when>
                <when test="publication == 'PENDING'"> AND a.status != 'WITHDRAWN' AND a.current_version_id IS NULL </when>
                <when test="publication == 'PUBLISHED'"> AND a.status != 'WITHDRAWN' AND a.current_version_id IS NOT NULL </when>
              </choose>
              ORDER BY
              <if test="library != null and library.recent"> b.visited_at DESC, </if>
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
            @Param("library") com.contentaiops.platform.application.port.out.asset.AssetListFilter.Library library,
            @Param("broad") boolean broad,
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
