package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.infrastructure.persistence.entity.AssetVersionRow;
import com.contentaiops.platform.infrastructure.persistence.entity.VersionDecisionRow;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.*;

@Mapper
public interface AssetVersionMapper {
    @Update(
            "UPDATE asset SET current_version_id = #{versionId}, updated_at = now(), lock_version = lock_version + 1 WHERE workspace_id = #{workspaceId} AND id = #{assetId}")
    int setCurrent(
            @Param("workspaceId") UUID workspaceId, @Param("assetId") UUID assetId, @Param("versionId") UUID versionId);

    @Update(
            "UPDATE asset SET current_version_id = NULL, updated_at = now(), lock_version = lock_version + 1 WHERE workspace_id = #{workspaceId} AND id = #{assetId} AND current_version_id = #{versionId}")
    int clearCurrent(
            @Param("workspaceId") UUID workspaceId, @Param("assetId") UUID assetId, @Param("versionId") UUID versionId);

    String COLUMNS =
            "id, workspace_id, asset_id, version_number, previous_version_id, request_key, content::text AS content, "
                    + "created_by, created_at, status, license_status, reviewer_id, review_comment, publication::text AS publication, lock_version";

    @Select("SELECT id::text FROM asset WHERE workspace_id = #{workspaceId} AND id = #{assetId} FOR NO KEY UPDATE")
    String lockAsset(@Param("workspaceId") UUID workspaceId, @Param("assetId") UUID assetId);

    @Select(
            "SELECT coalesce(max(version_number), 0) + 1 FROM asset_version WHERE workspace_id = #{workspaceId} AND asset_id = #{assetId}")
    int nextNumber(@Param("workspaceId") UUID workspaceId, @Param("assetId") UUID assetId);

    @Select("SELECT " + COLUMNS
            + " FROM asset_version WHERE workspace_id = #{workspaceId} AND asset_id = #{assetId} AND id = #{versionId}")
    AssetVersionRow find(
            @Param("workspaceId") UUID workspaceId, @Param("assetId") UUID assetId, @Param("versionId") UUID versionId);

    @Select("SELECT " + COLUMNS + " FROM asset_version WHERE workspace_id = #{workspaceId} AND id = #{versionId}")
    AssetVersionRow findByWorkspaceAndId(@Param("workspaceId") UUID workspaceId, @Param("versionId") UUID versionId);

    @Select(
            "SELECT " + COLUMNS
                    + " FROM asset_version WHERE workspace_id = #{workspaceId} AND asset_id = #{assetId} AND created_by = #{actorId} AND request_key = #{requestKey}")
    AssetVersionRow findRequest(
            @Param("workspaceId") UUID workspaceId,
            @Param("assetId") UUID assetId,
            @Param("actorId") UUID actorId,
            @Param("requestKey") UUID requestKey);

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

    @Insert(
            """
            INSERT INTO asset_version (id, workspace_id, asset_id, version_number, previous_version_id, request_key,
                content, created_by, created_at, status, license_status, reviewer_id, review_comment, publication, lock_version)
            VALUES (#{id}, #{workspaceId}, #{assetId}, #{versionNumber}, #{previousVersionId}, #{requestKey},
                CAST(#{content} AS jsonb), #{createdBy}, #{createdAt}, #{status}, #{licenseStatus},
                #{reviewerId}, #{reviewComment}, CAST(#{publication} AS jsonb), #{lockVersion})
            """)
    int insert(AssetVersionRow version);

    @Insert(
            "INSERT INTO asset_version_file (workspace_id, version_id, file_id) VALUES (#{workspaceId}, #{versionId}, #{fileId})")
    int attach(
            @Param("workspaceId") UUID workspaceId, @Param("versionId") UUID versionId, @Param("fileId") UUID fileId);

    @Update(
            """
            UPDATE asset_version SET status = #{status}, license_status = #{licenseStatus}, reviewer_id = #{reviewerId},
                review_comment = #{reviewComment}, publication = CAST(#{publication} AS jsonb), lock_version = #{lockVersion}
            WHERE workspace_id = #{workspaceId} AND asset_id = #{assetId} AND id = #{id} AND lock_version = #{lockVersion} - 1
            """)
    int update(AssetVersionRow version);

    @Insert(
            """
            INSERT INTO asset_version_decision (id, workspace_id, version_id, actor_id, decision, reason, created_at, checks)
            VALUES (#{id}, #{workspaceId}, #{versionId}, #{actorId}, #{decision}, #{reason}, #{createdAt}, CAST(#{checks} AS jsonb))
            """)
    int appendDecision(VersionDecisionRow decision);

    @Select(
            "SELECT id, workspace_id, version_id, actor_id, decision, reason, created_at, checks::text AS checks FROM asset_version_decision WHERE workspace_id = #{workspaceId} AND version_id = #{versionId} ORDER BY created_at, id LIMIT #{limit} OFFSET #{offset}")
    List<VersionDecisionRow> decisions(
            @Param("workspaceId") UUID workspaceId,
            @Param("versionId") UUID versionId,
            @Param("offset") long offset,
            @Param("limit") int limit);
}
