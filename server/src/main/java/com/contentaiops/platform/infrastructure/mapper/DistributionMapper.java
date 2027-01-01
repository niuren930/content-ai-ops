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

    /** 已停用的清单绑定不出现在领取目录或待领消息中，取用仍须应用层验证实际实现。 */
    String ENABLED_RELEASE =
            """
        AND NOT EXISTS (SELECT FROM release_binding rb WHERE rb.workspace_id=v.workspace_id AND rb.revision_id=v.id
          AND NOT (SELECT b.enabled FROM industry_binding b WHERE b.workspace_id=rb.workspace_id AND b.module=rb.module ORDER BY b.epoch DESC LIMIT 1))
        """;
    /** 分页查询受众在当前时间窗口可用的 OPEN 发布清单，依据当前修订的开闭时间过滤。 */
    @Select(
            """
            SELECT release.* FROM content_release release
            JOIN release_revision v
              ON v.workspace_id = release.workspace_id
             AND v.release_id = release.id
             AND v.revision_no = release.current_revision_no
            WHERE release.workspace_id = #{workspaceId}
              AND release.status = 'OPEN'
              AND v.audience = #{audience}
              AND v.open_from <= #{now}
              AND #{now} < v.open_until
            """
                    + ENABLED_RELEASE
                    + """
            ORDER BY v.open_from, release.id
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

    /** 按修订记录名单冻结时刻，历史报表不反推当时的成员。 */
    @Insert(
            "INSERT INTO release_target_snapshot(workspace_id,revision_id,captured_at) VALUES(#{workspaceId},#{revisionId},#{capturedAt})")
    void startTargets(
            @Param("workspaceId") UUID workspaceId,
            @Param("revisionId") UUID revisionId,
            @Param("capturedAt") OffsetDateTime capturedAt);

    /** 批量写入快照成员；复合外键阻断跨空间引用。 */
    @Insert(
            """
      <script>INSERT INTO release_target_member(workspace_id,revision_id,user_id) VALUES
      <foreach collection="users" item="id" separator=",">(#{workspaceId},#{revisionId},#{id})</foreach></script>
      """)
    void addTargets(
            @Param("workspaceId") UUID workspaceId,
            @Param("revisionId") UUID revisionId,
            @Param("users") List<UUID> users);

    /** 空名单也记录已核对，不能把老清单误判为无人应领。 */
    @Insert("INSERT INTO release_unit_capture(workspace_id,revision_id) VALUES(#{workspaceId},#{revisionId})")
    void beginUnitCapture(@Param("workspaceId") UUID workspaceId, @Param("revisionId") UUID revisionId);
    /** 只从已判定有权的目标成员中取出归属，冻结名称，绝不扩大领取范围。 */
    @Insert(
            """
        INSERT INTO release_unit_member(workspace_id,revision_id,user_id,unit_id,unit_name)
        SELECT t.workspace_id,t.revision_id,t.user_id,u.id,u.name FROM release_target_member t
          JOIN membership_unit m ON m.workspace_id=t.workspace_id AND m.user_id=t.user_id
          JOIN workspace_unit u ON u.workspace_id=m.workspace_id AND u.id=m.unit_id AND u.enabled
        WHERE t.workspace_id=#{workspaceId} AND t.revision_id=#{revisionId}
        """)
    void captureUnitMembers(@Param("workspaceId") UUID workspaceId, @Param("revisionId") UUID revisionId);

    /** 总量和名单复用同一口径，不能用一次领取或重复确认抵消其他待领项。 */
    String TARGET_PROGRESS =
            """
        WITH package AS (
          SELECT count(*) AS total FROM release_item WHERE workspace_id=#{workspaceId} AND release_revision_id=#{revisionId}
        ), progress AS (
          SELECT t.user_id, count(DISTINCT c.release_item_id) AS claimed,
                 count(DISTINCT c.release_item_id) FILTER (WHERE
        """
                    + CONFIRMED
                    + """
                 ) AS confirmed
          FROM release_target_member t LEFT JOIN content_claim c
            ON c.workspace_id=t.workspace_id AND c.release_revision_id=t.revision_id AND c.consumer_id=t.user_id
          WHERE t.workspace_id=#{workspaceId} AND t.revision_id=#{revisionId}
          GROUP BY t.user_id
        )
        """;

    /** 无快照返回空，有快照时即使名单为空也返回捕获时刻。 */
    @Select(
            TARGET_PROGRESS
                    + """
        SELECT s.captured_at, count(p.user_id) AS expected,
               count(p.user_id) FILTER (WHERE p.claimed=package.total) AS complete,
               count(p.user_id) FILTER (WHERE p.confirmed=package.total) AS confirmed
        FROM release_target_snapshot s CROSS JOIN package LEFT JOIN progress p ON true
        WHERE s.workspace_id=#{workspaceId} AND s.revision_id=#{revisionId} GROUP BY s.captured_at
        """)
    DistributionRepository.TargetCounts targetCounts(
            @Param("workspaceId") UUID workspaceId, @Param("revisionId") UUID revisionId);

    /** 分页结果按待领数量和账号标识稳定排序，不暴露登录名。 */
    @Select(
            TARGET_PROGRESS
                    + """
        SELECT p.user_id, u.display_name, package.total - p.claimed AS missing
        FROM progress p JOIN user_account u ON u.id=p.user_id CROSS JOIN package
        WHERE p.claimed < package.total ORDER BY missing DESC,p.user_id LIMIT #{limit} OFFSET #{offset}
        """)
    List<DistributionRepository.MissingRecipient> missingRecipients(
            @Param("workspaceId") UUID workspaceId,
            @Param("revisionId") UUID revisionId,
            @Param("offset") long offset,
            @Param("limit") int limit);

    /** 先计算每个人的整包进度再归并到开放时所在单位，不允许拼接多人分别领取的内容项。 */
    String UNIT_PROGRESS = TARGET_PROGRESS
            + """
        , unit_progress AS (
            SELECT m.unit_id, m.unit_name AS name, count(*) AS expected,
                count(*) FILTER (WHERE p.claimed=package.total) AS complete,
                count(*) FILTER (WHERE p.confirmed=package.total) AS confirmed
            FROM progress p CROSS JOIN package
              LEFT JOIN release_unit_member m ON m.workspace_id=#{workspaceId} AND m.revision_id=#{revisionId} AND m.user_id=p.user_id
            GROUP BY m.unit_id,m.unit_name
        )
        """;
    /** 归属为空的成员单列人数，只统计非空单位。无捕获记录则不返回任何行。 */
    @Select(
            UNIT_PROGRESS
                    + """
        SELECT s.captured_at, count(u.unit_id) AS expected,
            count(u.unit_id) FILTER (WHERE u.complete>0) AS complete,
            count(u.unit_id) FILTER (WHERE u.confirmed>0) AS confirmed,
            count(u.unit_id) FILTER (WHERE u.complete=u.expected) AS all_complete,
            count(u.unit_id) FILTER (WHERE u.confirmed=u.expected) AS all_confirmed,
            coalesce(max(u.expected) FILTER (WHERE u.unit_id IS NULL),0) AS unassigned
        FROM release_unit_capture f JOIN release_target_snapshot s USING(workspace_id,revision_id)
          LEFT JOIN unit_progress u ON true
        WHERE f.workspace_id=#{workspaceId} AND f.revision_id=#{revisionId} GROUP BY s.captured_at
        """)
    DistributionRepository.UnitCounts unitCounts(
            @Param("workspaceId") UUID workspaceId, @Param("revisionId") UUID revisionId);
    /** 先显示无人领齐和无人确认的单位，再列其余单位，名称相同时按标识排序。 */
    @Select(
            UNIT_PROGRESS
                    + """
        SELECT unit_id,name,expected,complete,confirmed FROM unit_progress WHERE unit_id IS NOT NULL
          AND (#{filter}='ALL' OR (#{filter}='NO_RECIPIENT' AND complete=0) OR (#{filter}='INCOMPLETE' AND complete<expected)
               OR (#{filter}='NO_CONFIRMATION' AND confirmed=0) OR (#{filter}='NOT_ALL_CONFIRMED' AND confirmed<expected))
        ORDER BY (complete>0),(confirmed>0),(confirmed=expected),name,unit_id LIMIT #{limit} OFFSET #{offset}
        """)
    List<DistributionRepository.UnitLine> unitLines(
            @Param("workspaceId") UUID workspaceId,
            @Param("revisionId") UUID revisionId,
            @Param("offset") long offset,
            @Param("limit") int limit,
            @Param("filter") DistributionRepository.UnitFilter filter);

    /** 只在开放时的应领名单内统计历史事件，下载和确认分别按人去重，未领取项仍保留。 */
    @Select(
            """
        WITH records AS (
          SELECT c.release_item_id,c.consumer_id,EXISTS(SELECT 1 FROM claim_access_event e
            WHERE e.workspace_id=c.workspace_id AND e.claim_id=c.id AND e.event_type='DOWNLOADED') AS downloaded,
        """
                    + CONFIRMED
                    + """
            AS confirmed FROM content_claim c JOIN release_target_member t ON t.workspace_id=c.workspace_id
               AND t.revision_id=c.release_revision_id AND t.user_id=c.consumer_id
          WHERE c.workspace_id=#{workspaceId} AND c.release_revision_id=#{revisionId}
        )
        SELECT i.id AS item_id,i.title,count(DISTINCT c.consumer_id) AS claimed,
               count(DISTINCT c.consumer_id) FILTER(WHERE c.downloaded) AS downloaded,
               count(DISTINCT c.consumer_id) FILTER(WHERE c.confirmed) AS confirmed
        FROM release_item i LEFT JOIN records c ON c.release_item_id=i.id
        WHERE i.workspace_id=#{workspaceId} AND i.release_revision_id=#{revisionId}
        GROUP BY GROUPING SETS ((),(i.id,i.title)) ORDER BY i.id NULLS FIRST
        """)
    List<DistributionRepository.Usage> usage(
            @Param("workspaceId") UUID workspaceId, @Param("revisionId") UUID revisionId);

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
