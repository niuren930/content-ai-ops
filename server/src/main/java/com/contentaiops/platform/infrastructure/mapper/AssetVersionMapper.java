package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.infrastructure.persistence.entity.AssetVersionRow;
import com.contentaiops.platform.infrastructure.persistence.entity.VersionDecisionRow;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.*;

@Mapper
public interface AssetVersionMapper {
    /** 设置资产当前版本指针并递增资产的乐观锁版本号。 */
    @Update(
            "UPDATE asset SET current_version_id = #{versionId}, updated_at = now(), lock_version = lock_version + 1 WHERE workspace_id = #{workspaceId} AND id = #{assetId}")
    int setCurrent(
            @Param("workspaceId") UUID workspaceId, @Param("assetId") UUID assetId, @Param("versionId") UUID versionId);

    /** 仅当资产当前版本指针等于指定版本时清空，避免误清并发切换后的版本。 */
    @Update(
            "UPDATE asset SET current_version_id = NULL, updated_at = now(), lock_version = lock_version + 1 WHERE workspace_id = #{workspaceId} AND id = #{assetId} AND current_version_id = #{versionId}")
    int clearCurrent(
            @Param("workspaceId") UUID workspaceId, @Param("assetId") UUID assetId, @Param("versionId") UUID versionId);

    String COLUMNS =
            "id, workspace_id, asset_id, version_number, previous_version_id, request_key, content::text AS content, "
                    + "created_by, created_at, status, license_status, reviewer_id, review_comment, publication::text AS publication, lock_version";

    /** 按工作空间与资产 ID 对资产行加锁（FOR NO KEY UPDATE），返回文本 ID，不存在时返回 null，用于串行化版本号分配。 */
    @Select("SELECT id::text FROM asset WHERE workspace_id = #{workspaceId} AND id = #{assetId} FOR NO KEY UPDATE")
    String lockAsset(@Param("workspaceId") UUID workspaceId, @Param("assetId") UUID assetId);

    /** 计算资产下一个版本号，即当前最大版本号加一；无历史版本时从 1 开始。 */
    @Select(
            "SELECT coalesce(max(version_number), 0) + 1 FROM asset_version WHERE workspace_id = #{workspaceId} AND asset_id = #{assetId}")
    int nextNumber(@Param("workspaceId") UUID workspaceId, @Param("assetId") UUID assetId);

    /** 按工作空间、资产与版本 ID 查询版本行，JSON 列以文本形式返回。 */
    @Select("SELECT " + COLUMNS
            + " FROM asset_version WHERE workspace_id = #{workspaceId} AND asset_id = #{assetId} AND id = #{versionId}")
    AssetVersionRow find(
            @Param("workspaceId") UUID workspaceId, @Param("assetId") UUID assetId, @Param("versionId") UUID versionId);

    /** 按工作空间与版本 ID 查询版本行，不限定所属资产。 */
    @Select("SELECT " + COLUMNS + " FROM asset_version WHERE workspace_id = #{workspaceId} AND id = #{versionId}")
    AssetVersionRow findByWorkspaceAndId(@Param("workspaceId") UUID workspaceId, @Param("versionId") UUID versionId);

    /** 按工作空间、资产、创建人与幂等请求键查询版本，用于请求重放。 */
    @Select(
            "SELECT " + COLUMNS
                    + " FROM asset_version WHERE workspace_id = #{workspaceId} AND asset_id = #{assetId} AND created_by = #{actorId} AND request_key = #{requestKey}")
    AssetVersionRow findRequest(
            @Param("workspaceId") UUID workspaceId,
            @Param("assetId") UUID assetId,
            @Param("actorId") UUID actorId,
            @Param("requestKey") UUID requestKey);

    /** 按版本号倒序分页查询资产版本；指定 restrictedActorId 时仅返回其创建或审核的版本。 */
    @Select("<script>SELECT " + COLUMNS
            + " FROM asset_version WHERE workspace_id = #{workspaceId} AND asset_id = #{assetId} "
            + "<if test='restrictedActorId != null'> AND (created_by = #{restrictedActorId} OR reviewer_id = #{restrictedActorId}) </if>"
            + " ORDER BY version_number DESC LIMIT #{limit} OFFSET #{offset}</script>")
    List<AssetVersionRow> list(
            @Param("workspaceId") UUID workspaceId,
            @Param("assetId") UUID assetId,
            @Param("restrictedActorId") UUID restrictedActorId,
            @Param("offset") long offset,
            @Param("limit") int limit);

    /** 插入资产版本，JSONB 字段以 JSON 文本经 CAST 写入。 */
    @Insert(
            """
            INSERT INTO asset_version (id, workspace_id, asset_id, version_number, previous_version_id, request_key,
                content, created_by, created_at, status, license_status, reviewer_id, review_comment, publication, lock_version)
            VALUES (#{id}, #{workspaceId}, #{assetId}, #{versionNumber}, #{previousVersionId}, #{requestKey},
                CAST(#{content} AS jsonb), #{createdBy}, #{createdAt}, #{status}, #{licenseStatus},
                #{reviewerId}, #{reviewComment}, CAST(#{publication} AS jsonb), #{lockVersion})
            """)
    int insert(AssetVersionRow version);

    /** 写入版本与文件对象关联，记录版本快照包含的文件。 */
    @Insert(
            "INSERT INTO asset_version_file (workspace_id, version_id, file_id) VALUES (#{workspaceId}, #{versionId}, #{fileId})")
    int attach(
            @Param("workspaceId") UUID workspaceId, @Param("versionId") UUID versionId, @Param("fileId") UUID fileId);

    /** 以乐观锁更新版本审核状态和发布范围；WHERE 使用 lockVersion - 1 匹配旧版本。 */
    @Update(
            """
            UPDATE asset_version SET status = #{status}, license_status = #{licenseStatus}, reviewer_id = #{reviewerId},
                review_comment = #{reviewComment}, publication = CAST(#{publication} AS jsonb), lock_version = #{lockVersion}
            WHERE workspace_id = #{workspaceId} AND asset_id = #{assetId} AND id = #{id} AND lock_version = #{lockVersion} - 1
            """)
    int update(AssetVersionRow version);

    /** 追加版本审核决策记录，检查项以 JSONB 文本写入。 */
    @Insert(
            """
            INSERT INTO asset_version_decision (id, workspace_id, version_id, actor_id, decision, reason, created_at, checks)
            VALUES (#{id}, #{workspaceId}, #{versionId}, #{actorId}, #{decision}, #{reason}, #{createdAt}, CAST(#{checks} AS jsonb))
            """)
    int appendDecision(VersionDecisionRow decision);

    /** 按创建时间与 ID 升序分页查询版本的审核决策记录。 */
    @Select(
            "SELECT id, workspace_id, version_id, actor_id, decision, reason, created_at, checks::text AS checks FROM asset_version_decision WHERE workspace_id = #{workspaceId} AND version_id = #{versionId} ORDER BY created_at, id LIMIT #{limit} OFFSET #{offset}")
    List<VersionDecisionRow> decisions(
            @Param("workspaceId") UUID workspaceId,
            @Param("versionId") UUID versionId,
            @Param("offset") long offset,
            @Param("limit") int limit);
}
