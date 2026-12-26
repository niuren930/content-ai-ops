package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.infrastructure.persistence.entity.DistributionRows;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface DistributionMapper {
    @Select(
            """
            SELECT * FROM content_release
            WHERE workspace_id = #{workspaceId} AND id = #{releaseId}
            """)
    DistributionRows.ReleaseRow findRelease(@Param("workspaceId") UUID workspaceId, @Param("releaseId") UUID releaseId);

    @Select(
            """
            SELECT id::text FROM content_release
            WHERE workspace_id = #{workspaceId} AND id = #{releaseId}
            FOR UPDATE
            """)
    String lockRelease(@Param("workspaceId") UUID workspaceId, @Param("releaseId") UUID releaseId);

    @Select(
            """
            SELECT * FROM content_release
            WHERE workspace_id = #{workspaceId} AND created_by = #{actorId} AND request_key = #{requestKey}
            """)
    DistributionRows.ReleaseRow findReleaseByRequest(
            @Param("workspaceId") UUID workspaceId,
            @Param("actorId") UUID actorId,
            @Param("requestKey") UUID requestKey);

    @Select(
            """
            <script>
            SELECT * FROM content_release
            WHERE workspace_id = #{workspaceId}
              <if test="status != null">AND status = #{status}</if>
            ORDER BY updated_at DESC, id
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<DistributionRows.ReleaseRow> listReleases(
            @Param("workspaceId") UUID workspaceId,
            @Param("status") String status,
            @Param("offset") long offset,
            @Param("limit") int limit);

    @Select(
            """
            SELECT release.* FROM content_release release
            JOIN release_revision revision
              ON revision.workspace_id = release.workspace_id
             AND revision.release_id = release.id
             AND revision.revision_no = release.current_revision_no
            WHERE release.workspace_id = #{workspaceId}
              AND release.status = 'OPEN'
              AND revision.audience = #{audience}
              AND revision.open_from <= #{now}
              AND #{now} < revision.open_until
            ORDER BY revision.open_from, release.id
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<DistributionRows.ReleaseRow> listAvailableReleases(
            @Param("workspaceId") UUID workspaceId,
            @Param("audience") String audience,
            @Param("now") OffsetDateTime now,
            @Param("offset") long offset,
            @Param("limit") int limit);

    @Select(
            """
            SELECT * FROM content_release
            WHERE workspace_id = #{workspaceId} AND plan_id = #{planId}
              AND status <> 'INVALIDATED'
            ORDER BY updated_at DESC, id
            """)
    List<DistributionRows.ReleaseRow> listReleasesByPlan(
            @Param("workspaceId") UUID workspaceId, @Param("planId") UUID planId);

    @Select(
            """
            SELECT DISTINCT release.* FROM content_release release
            JOIN release_revision revision
              ON revision.workspace_id = release.workspace_id
             AND revision.release_id = release.id
             AND revision.revision_no = release.current_revision_no
            JOIN release_item item
              ON item.workspace_id = revision.workspace_id
             AND item.release_revision_id = revision.id
            WHERE release.workspace_id = #{workspaceId}
              AND item.asset_version_id = #{versionId}
              AND release.status <> 'INVALIDATED'
            ORDER BY release.updated_at DESC, release.id
            """)
    List<DistributionRows.ReleaseRow> listReleasesContainingVersion(
            @Param("workspaceId") UUID workspaceId, @Param("versionId") UUID versionId);

    @Insert(
            """
            INSERT INTO content_release
                (id, workspace_id, plan_id, status, current_revision_no, request_key,
                 created_by, created_at, updated_by, updated_at, lock_version)
            VALUES
                (#{id}, #{workspaceId}, #{planId}, #{status}, #{currentRevisionNo}, #{requestKey},
                 #{createdBy}, #{createdAt}, #{updatedBy}, #{updatedAt}, #{lockVersion})
            """)
    int insertRelease(DistributionRows.ReleaseRow row);

    @Update(
            """
            UPDATE content_release
            SET status = #{status}, current_revision_no = #{currentRevisionNo},
                updated_by = #{updatedBy}, updated_at = #{updatedAt}, lock_version = #{lockVersion}
            WHERE workspace_id = #{workspaceId} AND id = #{id} AND lock_version = #{lockVersion} - 1
            """)
    int updateRelease(DistributionRows.ReleaseRow row);

    @Select(
            """
            SELECT * FROM release_revision
            WHERE workspace_id = #{workspaceId} AND release_id = #{releaseId}
              AND revision_no = #{revisionNo}
            """)
    DistributionRows.ReleaseRevisionRow findRevision(
            @Param("workspaceId") UUID workspaceId,
            @Param("releaseId") UUID releaseId,
            @Param("revisionNo") int revisionNo);

    @Insert(
            """
            INSERT INTO release_revision
                (id, workspace_id, release_id, revision_no, title, purpose, audience, channel,
                 region, timezone, use_from, use_until, open_from, open_until, note, created_by, created_at)
            VALUES
                (#{id}, #{workspaceId}, #{releaseId}, #{revisionNo}, #{title}, #{purpose}, #{audience},
                 #{channel}, #{region}, #{timezone}, #{useFrom}, #{useUntil}, #{openFrom}, #{openUntil},
                 #{note}, #{createdBy}, #{createdAt})
            """)
    int insertRevision(DistributionRows.ReleaseRevisionRow row);

    @Insert(
            """
            INSERT INTO release_item
                (id, workspace_id, release_revision_id, asset_id, asset_version_id,
                 title, type_code, created_at)
            VALUES
                (#{id}, #{workspaceId}, #{releaseRevisionId}, #{assetId}, #{assetVersionId},
                 #{title}, #{typeCode}, #{createdAt})
            """)
    int insertItem(DistributionRows.ReleaseItemRow row);

    @Select(
            """
            SELECT * FROM release_item
            WHERE workspace_id = #{workspaceId} AND release_revision_id = #{releaseRevisionId}
              AND id = #{releaseItemId}
            """)
    DistributionRows.ReleaseItemRow findItem(
            @Param("workspaceId") UUID workspaceId,
            @Param("releaseRevisionId") UUID releaseRevisionId,
            @Param("releaseItemId") UUID releaseItemId);

    @Select(
            """
            SELECT * FROM release_item
            WHERE workspace_id = #{workspaceId} AND release_revision_id = #{releaseRevisionId}
            ORDER BY created_at, id
            """)
    List<DistributionRows.ReleaseItemRow> listItems(
            @Param("workspaceId") UUID workspaceId, @Param("releaseRevisionId") UUID releaseRevisionId);

    @Select(
            """
            SELECT * FROM channel_receipt
            WHERE workspace_id = #{workspaceId} AND verifier_id = #{verifierId}
              AND request_key = #{requestKey}
            """)
    DistributionRows.ChannelReceiptRow findReceiptByRequest(
            @Param("workspaceId") UUID workspaceId,
            @Param("verifierId") UUID verifierId,
            @Param("requestKey") UUID requestKey);

    @Insert(
            """
            INSERT INTO channel_receipt
                (id, workspace_id, release_id, release_revision_id, release_item_id,
                 asset_version_id, target_identity, entry_url, evidence, status, verifier_id,
                 verified_at, note, request_key, created_at)
            VALUES
                (#{id}, #{workspaceId}, #{releaseId}, #{releaseRevisionId}, #{releaseItemId},
                 #{assetVersionId}, #{targetIdentity}, #{entryUrl}, #{evidence}, #{status}, #{verifierId},
                 #{verifiedAt}, #{note}, #{requestKey}, #{createdAt})
            """)
    int insertReceipt(DistributionRows.ChannelReceiptRow row);

    @Select(
            """
            SELECT * FROM channel_receipt
            WHERE workspace_id = #{workspaceId} AND release_id = #{releaseId}
              AND release_revision_id = #{releaseRevisionId}
            ORDER BY created_at DESC, id DESC
            """)
    List<DistributionRows.ChannelReceiptRow> listReceipts(
            @Param("workspaceId") UUID workspaceId,
            @Param("releaseId") UUID releaseId,
            @Param("releaseRevisionId") UUID releaseRevisionId);

    @Select(
            """
            SELECT * FROM content_claim
            WHERE workspace_id = #{workspaceId} AND id = #{claimId}
            """)
    DistributionRows.ClaimRow findClaim(@Param("workspaceId") UUID workspaceId, @Param("claimId") UUID claimId);

    @Select(
            """
            SELECT * FROM content_claim
            WHERE workspace_id = #{workspaceId} AND consumer_id = #{consumerId}
              AND request_key = #{requestKey}
            """)
    DistributionRows.ClaimRow findClaimByRequest(
            @Param("workspaceId") UUID workspaceId,
            @Param("consumerId") UUID consumerId,
            @Param("requestKey") UUID requestKey);

    @Select(
            """
            <script>
            SELECT * FROM content_claim
            WHERE workspace_id = #{workspaceId}
              <if test="consumerId != null">AND consumer_id = #{consumerId}</if>
              <if test="releaseId != null">AND release_id = #{releaseId}</if>
            ORDER BY claimed_at DESC, id
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<DistributionRows.ClaimRow> listClaims(
            @Param("workspaceId") UUID workspaceId,
            @Param("consumerId") UUID consumerId,
            @Param("releaseId") UUID releaseId,
            @Param("offset") long offset,
            @Param("limit") int limit);

    @Insert(
            """
            INSERT INTO content_claim
                (id, workspace_id, release_id, release_revision_id, release_item_id,
                 asset_version_id, audience, consumer_id, status, request_key, claimed_at,
                 invalidated_at, invalidation_reason, lock_version)
            VALUES
                (#{id}, #{workspaceId}, #{releaseId}, #{releaseRevisionId}, #{releaseItemId},
                 #{assetVersionId}, #{audience}, #{consumerId}, #{status}, #{requestKey}, #{claimedAt},
                 #{invalidatedAt}, #{invalidationReason}, #{lockVersion})
            """)
    int insertClaim(DistributionRows.ClaimRow row);

    @Update(
            """
            UPDATE content_claim
            SET status = #{status}, invalidated_at = #{invalidatedAt},
                invalidation_reason = #{invalidationReason}, lock_version = #{lockVersion}
            WHERE workspace_id = #{workspaceId} AND id = #{id} AND lock_version = #{lockVersion} - 1
            """)
    int updateClaim(DistributionRows.ClaimRow row);

    @Update(
            """
            UPDATE content_claim
            SET status = 'INVALIDATED', invalidated_at = #{now},
                invalidation_reason = #{reason}, lock_version = lock_version + 1
            WHERE workspace_id = #{workspaceId} AND release_id = #{releaseId} AND status = 'ACTIVE'
            """)
    int invalidateClaims(
            @Param("workspaceId") UUID workspaceId,
            @Param("releaseId") UUID releaseId,
            @Param("reason") String reason,
            @Param("now") OffsetDateTime now);

    @Insert(
            """
            INSERT INTO claim_access_event
                (id, workspace_id, claim_id, actor_id, event_type, file_id, detail, occurred_at)
            VALUES
                (#{id}, #{workspaceId}, #{claimId}, #{actorId}, #{eventType}, #{fileId}, #{detail}, #{occurredAt})
            """)
    int insertClaimEvent(DistributionRows.ClaimAccessEventRow row);

    @Select(
            """
            SELECT * FROM claim_access_event
            WHERE workspace_id = #{workspaceId} AND claim_id = #{claimId}
            ORDER BY occurred_at DESC, id DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<DistributionRows.ClaimAccessEventRow> listClaimEvents(
            @Param("workspaceId") UUID workspaceId,
            @Param("claimId") UUID claimId,
            @Param("offset") long offset,
            @Param("limit") int limit);

    @Select(
            """
            SELECT * FROM external_copy_disposition
            WHERE workspace_id = #{workspaceId} AND id = #{dispositionId}
            """)
    DistributionRows.ExternalCopyDispositionRow findDisposition(
            @Param("workspaceId") UUID workspaceId, @Param("dispositionId") UUID dispositionId);

    @Insert(
            """
            INSERT INTO external_copy_disposition
                (id, workspace_id, release_id, release_item_id, asset_version_id, target_identity,
                 entry_url, status, note, recorded_by, recorded_at, resolved_by, resolved_at, lock_version)
            VALUES
                (#{id}, #{workspaceId}, #{releaseId}, #{releaseItemId}, #{assetVersionId}, #{targetIdentity},
                 #{entryUrl}, #{status}, #{note}, #{recordedBy}, #{recordedAt}, #{resolvedBy}, #{resolvedAt},
                 #{lockVersion})
            ON CONFLICT (workspace_id, release_item_id, target_identity, asset_version_id) DO NOTHING
            """)
    int insertDisposition(DistributionRows.ExternalCopyDispositionRow row);

    @Select(
            """
            SELECT * FROM external_copy_disposition
            WHERE workspace_id = #{workspaceId} AND release_id = #{releaseId}
            ORDER BY recorded_at DESC, id
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<DistributionRows.ExternalCopyDispositionRow> listDispositions(
            @Param("workspaceId") UUID workspaceId,
            @Param("releaseId") UUID releaseId,
            @Param("offset") long offset,
            @Param("limit") int limit);

    @Update(
            """
            UPDATE external_copy_disposition
            SET status = #{status}, note = #{note}, resolved_by = #{resolvedBy},
                resolved_at = #{resolvedAt}, lock_version = #{lockVersion}
            WHERE workspace_id = #{workspaceId} AND id = #{id} AND lock_version = #{lockVersion} - 1
            """)
    int updateDisposition(DistributionRows.ExternalCopyDispositionRow row);
}
