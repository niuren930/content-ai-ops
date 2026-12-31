package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.application.port.out.distribution.DistributionRepository;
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
    /** 按工作空间与发布清单 ID 查询发布清单。 */
    @Select(
            """
            SELECT * FROM content_release
            WHERE workspace_id = #{workspaceId} AND id = #{releaseId}
            """)
    DistributionRows.ReleaseRow findRelease(@Param("workspaceId") UUID workspaceId, @Param("releaseId") UUID releaseId);

    /** 按工作空间与发布清单 ID 获取行级更新锁（FOR UPDATE），返回文本 ID，不存在时返回 null。 */
    @Select(
            """
            SELECT id::text FROM content_release
            WHERE workspace_id = #{workspaceId} AND id = #{releaseId}
            FOR UPDATE
            """)
    String lockRelease(@Param("workspaceId") UUID workspaceId, @Param("releaseId") UUID releaseId);

    /** 按工作空间、创建人与幂等请求键查询发布清单。 */
    @Select(
            """
            SELECT * FROM content_release
            WHERE workspace_id = #{workspaceId} AND created_by = #{actorId} AND request_key = #{requestKey}
            """)
    DistributionRows.ReleaseRow findReleaseByRequest(
            @Param("workspaceId") UUID workspaceId,
            @Param("actorId") UUID actorId,
            @Param("requestKey") UUID requestKey);

    /** 按工作空间与可选状态分页查询发布清单，使用更新时间与 ID 排序。 */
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

    /** 分页查询受众在当前时间窗口可用的 OPEN 发布清单，依据当前修订的开闭时间过滤。 */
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

    /** 查询计划下全部未作废（非 INVALIDATED）的发布清单。 */
    @Select(
            """
            SELECT * FROM content_release
            WHERE workspace_id = #{workspaceId} AND plan_id = #{planId}
              AND status <> 'INVALIDATED'
            ORDER BY updated_at DESC, id
            """)
    List<DistributionRows.ReleaseRow> listReleasesByPlan(
            @Param("workspaceId") UUID workspaceId, @Param("planId") UUID planId);

    /** 查询包含指定资产版本的未作废发布清单，关联当前修订的清单项并去重。 */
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

    /** 插入发布清单主表记录。 */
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

    /** 以乐观锁更新发布清单状态与当前修订号；WHERE 使用 lockVersion - 1 匹配旧版本。 */
    @Update(
            """
            UPDATE content_release
            SET status = #{status}, current_revision_no = #{currentRevisionNo},
                updated_by = #{updatedBy}, updated_at = #{updatedAt}, lock_version = #{lockVersion}
            WHERE workspace_id = #{workspaceId} AND id = #{id} AND lock_version = #{lockVersion} - 1
            """)
    int updateRelease(DistributionRows.ReleaseRow row);

    /** 按工作空间、发布清单与修订号查询发布清单修订。 */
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

    /** 插入不可变发布清单修订。 */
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

    /** 插入发布清单修订的资产版本内容项。 */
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

    /** 按工作空间、发布修订与内容项 ID 查询清单项。 */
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

    /** 按创建时间与 ID 升序查询发布修订的全部内容项。 */
    @Select(
            """
            SELECT * FROM release_item
            WHERE workspace_id = #{workspaceId} AND release_revision_id = #{releaseRevisionId}
            ORDER BY created_at, id
            """)
    List<DistributionRows.ReleaseItemRow> listItems(
            @Param("workspaceId") UUID workspaceId, @Param("releaseRevisionId") UUID releaseRevisionId);

    /** 按工作空间、核验人与幂等请求键查询渠道回执。 */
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

    /** 插入人工渠道回执记录。 */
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

    /** 按创建时间与 ID 倒序查询发布修订的渠道回执。 */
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

    /** 按工作空间与领取记录 ID 查询领取记录。 */
    @Select(
            """
            SELECT * FROM content_claim
            WHERE workspace_id = #{workspaceId} AND id = #{claimId}
            """)
    DistributionRows.ClaimRow findClaim(@Param("workspaceId") UUID workspaceId, @Param("claimId") UUID claimId);

    /** 按工作空间、领取人与幂等请求键查询领取记录。 */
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

    /** 明细与统计统一限制空间、清单及领取人。 */
    String CLAIM_SCOPE =
            """
            WHERE c.workspace_id = #{workspaceId}
              <if test="consumerId != null">AND c.consumer_id = #{consumerId}</if>
              <if test="releaseId != null">AND c.release_id = #{releaseId}</if>
            """;

    /** 以全部历史事件认定曾确认使用，不受详情页事件数量和撤回影响。 */
    String CONFIRMED =
            """
            EXISTS (SELECT 1 FROM claim_access_event e WHERE e.workspace_id = c.workspace_id
                    AND e.claim_id = c.id AND e.event_type = 'CONFIRMED_USE')
            """;

    /** 只在搜索时关联清单和内容，分页后仍由应用层检查实时下载资格。 */
    @Select(
            """
            <script>
            SELECT c.* FROM content_claim c
            <if test="filter.keyword != null">
                JOIN release_revision r ON r.workspace_id = c.workspace_id AND r.id = c.release_revision_id
                JOIN release_item i ON i.workspace_id = c.workspace_id AND i.id = c.release_item_id
            </if>
            """
                    + CLAIM_SCOPE
                    + """
            <if test="filter.keyword != null">
                AND EXISTS (SELECT FROM unnest(ARRAY[r.title, i.title, c.consumer_id::text, c.asset_version_id::text,
                            c.id::text, c.release_id::text]) AS field(value)
                            WHERE strpos(lower(field.value), lower(#{filter.keyword})) > 0)
            </if>
            <if test="filter.invalidated">AND c.status = 'INVALIDATED'</if>
            <if test="filter.confirmed">AND
            """
                    + CONFIRMED
                    + """
            </if>
            ORDER BY c.claimed_at DESC, c.id LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<DistributionRows.ClaimRow> listClaims(
            @Param("workspaceId") UUID workspaceId,
            @Param("consumerId") UUID consumerId,
            @Param("releaseId") UUID releaseId,
            @Param("filter") DistributionRepository.ClaimFilter filter,
            @Param("offset") long offset,
            @Param("limit") int limit);

    /** 每条领取只参与一次计数，已确认与已失效可以重叠。 */
    @Select(
            """
            <script>
            SELECT c.release_item_id, count(*) AS claimed, count(*) FILTER (WHERE
            """
                    + CONFIRMED
                    + """
            ) AS confirmed, count(*) FILTER (WHERE c.status = 'INVALIDATED') AS invalidated
            FROM content_claim c
            """
                    + CLAIM_SCOPE + " GROUP BY c.release_item_id ORDER BY c.release_item_id </script>")
    List<DistributionRepository.ClaimCount> claimCounts(
            @Param("workspaceId") UUID workspaceId,
            @Param("consumerId") UUID consumerId,
            @Param("releaseId") UUID releaseId);

    /** 仅取本人的记录，不让目录暴露同组其他成员的领取。 */
    @Select(
            """
            <script>
            SELECT DISTINCT ON (release_item_id) release_item_id, id AS claim_id FROM content_claim
            WHERE workspace_id = #{workspaceId} AND consumer_id = #{actorId} AND release_id IN
            <foreach collection="releaseIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            ORDER BY release_item_id, claimed_at DESC, id
            </script>
            """)
    List<DistributionRepository.OwnClaim> ownClaims(
            @Param("workspaceId") UUID workspaceId,
            @Param("actorId") UUID actorId,
            @Param("releaseIds") List<UUID> releaseIds);

    /** 插入受控领取记录。 */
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

    /** 以乐观锁更新领取状态与失效信息；WHERE 使用 lockVersion - 1 匹配旧版本。 */
    @Update(
            """
            UPDATE content_claim
            SET status = #{status}, invalidated_at = #{invalidatedAt},
                invalidation_reason = #{invalidationReason}, lock_version = #{lockVersion}
            WHERE workspace_id = #{workspaceId} AND id = #{id} AND lock_version = #{lockVersion} - 1
            """)
    int updateClaim(DistributionRows.ClaimRow row);

    /** 将发布清单下全部 ACTIVE 领取记录批量置为 INVALIDATED 并递增版本号。 */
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

    /** 追加领取访问证据事件。 */
    @Insert(
            """
            INSERT INTO claim_access_event
                (id, workspace_id, claim_id, actor_id, event_type, file_id, detail, occurred_at)
            VALUES
                (#{id}, #{workspaceId}, #{claimId}, #{actorId}, #{eventType}, #{fileId}, #{detail}, #{occurredAt})
            """)
    int insertClaimEvent(DistributionRows.ClaimAccessEventRow row);

    /** 按发生时间与 ID 倒序分页查询领取访问事件。 */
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

    /** 按工作空间与处置 ID 查询外部副本处置记录。 */
    @Select(
            """
            SELECT * FROM external_copy_disposition
            WHERE workspace_id = #{workspaceId} AND id = #{dispositionId}
            """)
    DistributionRows.ExternalCopyDispositionRow findDisposition(
            @Param("workspaceId") UUID workspaceId, @Param("dispositionId") UUID dispositionId);

    /** 幂等插入外部副本处置记录，依赖唯一键冲突时忽略写入。 */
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

    /** 按记录时间与 ID 倒序分页查询发布清单的外部副本处置记录。 */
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

    /** 以乐观锁更新外部副本处置状态与解决信息；WHERE 使用 lockVersion - 1 匹配旧版本。 */
    @Update(
            """
            UPDATE external_copy_disposition
            SET status = #{status}, note = #{note}, resolved_by = #{resolvedBy},
                resolved_at = #{resolvedAt}, lock_version = #{lockVersion}
            WHERE workspace_id = #{workspaceId} AND id = #{id} AND lock_version = #{lockVersion} - 1
            """)
    int updateDisposition(DistributionRows.ExternalCopyDispositionRow row);
}
