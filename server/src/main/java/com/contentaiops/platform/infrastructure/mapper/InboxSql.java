package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.application.port.out.inbox.InboxRepository.Filter;
import com.contentaiops.platform.application.port.out.inbox.InboxRepository.Scope;
import java.util.*;
import java.util.stream.*;
import org.apache.ibatis.annotations.Param;

/** 只拼接固定授权分支和参数占位符，禁止将客户端字段、标题或排序文本拼为 SQL。 */
public final class InboxSql {
    /** 仅提供 MyBatis 查询模板。 */
    private InboxSql() {}

    /** 复用看板的阅读边界，只有实际能推进的制作单才发出提醒。 */
    private static final String ORDERS =
            """
        SELECT CASE status WHEN 'UNASSIGNED' THEN 'ORDER_ASSIGN' WHEN 'ASSIGNED' THEN 'ORDER_ACCEPT'
          WHEN 'IN_PROGRESS' THEN 'ORDER_DELIVER' WHEN 'CHANGES_REQUESTED' THEN 'ORDER_REVISE'
          WHEN 'IN_REVIEW' THEN 'ORDER_REVIEW' WHEN 'APPROVED' THEN 'ORDER_PUBLISH' END,
          id,NULL::uuid,title,due_at,lock_version,updated_at
        FROM work_order WHERE workspace_id=#{scope.workspaceId}
        """
                    + WorkOrderMapper.READ_SCOPE
                            .replace("#{readScope}", "#{scope.readScope}")
                            .replace("#{actorId}", "#{scope.actorId}")
                    + """
        AND ((#{scope.priority.manage} AND status='UNASSIGNED')
          OR (#{scope.priority.review} AND status='IN_REVIEW' AND reviewer_id=#{scope.actorId})
          OR (#{scope.priority.publish} AND status='APPROVED')
          OR (#{scope.priority.execute} AND status IN ('ASSIGNED','IN_PROGRESS','CHANGES_REQUESTED') AND assignee_id=#{scope.actorId}))
        """;
    /** 版本仅标题可见，不把来源许可或审核意见复制进个人收件箱。修订登记后原退回项退出。 */
    private static final String VERSIONS =
            """
        SELECT CASE WHEN v.status='IN_REVIEW' THEN 'VERSION_REVIEW'
                    WHEN v.status='CHANGES_REQUESTED' THEN 'VERSION_REVISE'
                    WHEN v.status='PUBLISHED' THEN 'VERSION_EXPIRY'
                    WHEN v.license_status='VERIFIED' THEN 'VERSION_PUBLISH' ELSE 'VERSION_LICENSE' END,
               a.id,v.id,v.content->>'title',
               CASE WHEN v.status='PUBLISHED' THEN CAST(v.publication->>'until' AS timestamptz)
                    WHEN v.status='APPROVED' THEN CAST(v.content #>> '{sourceLicense,validUntil}' AS timestamptz) END,
               v.lock_version,v.created_at
        FROM asset_version v JOIN asset a ON a.workspace_id=v.workspace_id AND a.id=v.asset_id
        WHERE v.workspace_id=#{scope.workspaceId} AND a.status<>'WITHDRAWN'
          AND (#{scope.broadVersions} OR v.created_by=#{scope.actorId} OR v.reviewer_id=#{scope.actorId})
          AND ((#{scope.review} AND v.status='IN_REVIEW' AND v.reviewer_id=#{scope.actorId} AND v.created_by<>#{scope.actorId})
            OR (#{scope.write} AND v.status='CHANGES_REQUESTED' AND v.created_by=#{scope.actorId}
                AND (#{scope.broadWrite} OR a.created_by=CAST(#{scope.actorId} AS text))
                AND NOT EXISTS (SELECT FROM asset_version next WHERE next.workspace_id=v.workspace_id AND next.previous_version_id=v.id))
            OR (#{scope.publish} AND v.status='APPROVED' AND v.license_status IN ('UNKNOWN','VERIFIED'))
            OR (#{scope.publish} AND v.status='PUBLISHED' AND v.license_status='VERIFIED' AND a.current_version_id=v.id
                AND CAST(v.publication->>'until' AS timestamptz)<=#{scope.expiry}))
          AND
        """
                    + AssetMapper.HIDE_STAGING;
    /** 只对实际具有发放控制权的成员提示锁定、开放及尚未结束的副本处置。 */
    private static final String RELEASES =
            """
        SELECT CASE r.status WHEN 'DRAFT' THEN 'RELEASE_LOCK' WHEN 'LOCKED' THEN 'RELEASE_OPEN' ELSE 'RELEASE_DISPOSE' END,
          r.id,NULL::uuid,v.title,CASE WHEN r.status IN ('DRAFT','LOCKED') THEN v.open_until END,r.lock_version,r.updated_at
        FROM content_release r JOIN release_revision v ON v.workspace_id=r.workspace_id AND v.release_id=r.id AND v.revision_no=r.current_revision_no
        WHERE r.workspace_id=#{scope.workspaceId} AND (r.status IN ('DRAFT','LOCKED') OR
          (r.status='INVALIDATED' AND EXISTS (SELECT FROM external_copy_disposition d WHERE d.workspace_id=r.workspace_id
            AND d.release_id=r.id AND d.status='PENDING_DISPOSITION')))
        """;
    /** 已领取资料被撤回后，仅领取人本人可见停用提示，详情仍由领取记录接口复查。 */
    private static final String WITHDRAWALS =
            """
        SELECT DISTINCT ON (c.release_item_id) 'CLAIM_WITHDRAWN',c.id,NULL::uuid,i.title,NULL::timestamptz,c.lock_version,c.invalidated_at
        FROM content_claim c JOIN release_item i ON i.workspace_id=c.workspace_id AND i.id=c.release_item_id
        WHERE c.workspace_id=#{scope.workspaceId} AND c.consumer_id=#{scope.actorId} AND c.status='INVALIDATED'
        ORDER BY c.release_item_id,c.claimed_at DESC,c.id
        """;
    /** 目录按实际受众、本人有效领取和历史确认事件取一次。清单锁定版本不跟随新版本自动切换。 */
    private static final String CLAIMS =
            """
        SELECT CASE WHEN mine.id IS NULL THEN 'CLAIM_COLLECT' ELSE 'CLAIM_CONFIRM' END,
          coalesce(mine.id,r.id),i.id,i.title,v.open_until,coalesce(mine.lock_version, r.lock_version),coalesce(mine.claimed_at,r.updated_at)
        FROM content_release r JOIN release_revision v ON v.workspace_id=r.workspace_id AND v.release_id=r.id AND v.revision_no=r.current_revision_no
        JOIN membership_audience m ON m.workspace_id=r.workspace_id AND m.user_id=#{scope.actorId} AND m.audience=v.audience
        JOIN release_item i ON i.workspace_id=v.workspace_id AND i.release_revision_id=v.id
        JOIN asset a ON a.workspace_id=i.workspace_id AND a.id=i.asset_id AND a.status<>'WITHDRAWN'
        JOIN asset_version av ON av.workspace_id=i.workspace_id AND av.asset_id=i.asset_id AND av.id=i.asset_version_id
        LEFT JOIN LATERAL (
          SELECT c.id,c.lock_version,c.claimed_at FROM content_claim c WHERE c.workspace_id=i.workspace_id
            AND c.release_item_id=i.id AND c.consumer_id=#{scope.actorId} AND c.status='ACTIVE'
          ORDER BY c.claimed_at DESC,c.id LIMIT 1
        ) mine ON true
        WHERE r.workspace_id=#{scope.workspaceId} AND r.status='OPEN' AND v.open_from<=#{scope.now} AND v.open_until>#{scope.now}
        """
                    + DistributionMapper.ENABLED_RELEASE
                    + """
          AND av.status='PUBLISHED' AND av.license_status='VERIFIED'
          AND CAST(av.content #>> '{sourceLicense,validFrom}' AS timestamptz)<=#{scope.now}
          AND CAST(av.content #>> '{sourceLicense,validUntil}' AS timestamptz)>#{scope.now}
          AND NOT EXISTS (SELECT FROM asset_version_file vf JOIN file_object f ON f.workspace_id=vf.workspace_id AND f.id=vf.file_id
              WHERE vf.workspace_id=i.workspace_id AND vf.version_id=av.id AND
              (f.lifecycle_status<>'ACTIVE' OR f.upload_status<>'IMPORTED' OR f.security_status<>'CLEAN'))
          AND NOT EXISTS (SELECT FROM content_claim c WHERE c.workspace_id=i.workspace_id AND c.release_item_id=i.id
            AND c.consumer_id=#{scope.actorId} AND c.status='ACTIVE' AND
        """
                    + DistributionMapper.CONFIRMED + ")";
    /** 反馈处理人只看可读范围内的待跟进项，结果仅提示提交者本人。 */
    private static final String FEEDBACK =
            """
        SELECT CASE WHEN status IN ('CLOSED','REJECTED') THEN 'FEEDBACK_RESULT' ELSE 'FEEDBACK_HANDLE' END,
               id,NULL::uuid,scenario,NULL::timestamptz,lock_version,updated_at
        FROM feedback WHERE workspace_id=#{scope.workspaceId} AND (
          (#{scope.manageFeedback} AND (#{scope.broadFeedback} OR reporter_id=#{scope.actorId}) AND status IN ('OPEN','TRIAGED','ACTIONED'))
          OR (reporter_id=#{scope.actorId} AND status IN ('CLOSED','REJECTED')))
        """;
    /** 授权分支先收窄业务集，再按截止时刻分阶段生成稳定键。没有业务权限时使用类型明确的空集。 */
    private static String notices(Scope scope) {
        var queries = new ArrayList<String>();
        if (!scope.readScope().isEmpty()) queries.add(ORDERS);
        if (scope.versions() && (scope.review() || scope.write() || scope.publish())) queries.add(VERSIONS);
        if (scope.releases()) queries.add(RELEASES);
        if (scope.claims()) {
            queries.add(WITHDRAWALS);
            if (scope.use()) queries.add(CLAIMS);
        }
        if (scope.feedback()) queries.add(FEEDBACK);
        if (queries.isEmpty())
            queries.add(
                    "SELECT NULL::text,NULL::uuid,NULL::uuid,NULL::text,NULL::timestamptz,NULL::bigint,NULL::timestamptz WHERE false");
        return "WITH source(kind,target_id,detail_id,title,due_at,revision,changed_at) AS (("
                + String.join(") UNION ALL (", queries) + "))"
                + """
        , phased AS (
          SELECT *,CASE WHEN kind IN ('CLAIM_WITHDRAWN','RELEASE_DISPOSE') THEN 'WITHDRAWN'
            WHEN due_at<=#{scope.now} THEN 'LATE' WHEN due_at<=#{scope.soon} THEN 'SOON' ELSE 'NORMAL' END AS urgency FROM source
        ), notices AS (
          SELECT concat_ws(':',kind,coalesce(detail_id,target_id)::text,revision::text,urgency) AS notice_key,* FROM phased
        )
        """;
    }
    /** 只能关联当前成员自己的回执。 */
    private static final String RECEIPTS =
            """
        FROM notices n LEFT JOIN inbox_read ir ON ir.workspace_id=#{scope.workspaceId} AND ir.user_id=#{scope.actorId} AND ir.notice_key=n.notice_key
        """;
    /** 按撤回、逾期、临期、普通顺序展示，固定排序避免相同时间的提醒随机跨页。 */
    public static String list(@Param("scope") Scope scope, @Param("filter") Filter filter) {
        String condition =
                switch (filter) {
                    case ALL -> "";
                    case UNREAD -> " WHERE ir.notice_key IS NULL ";
                    case URGENT -> " WHERE n.urgency<>'NORMAL' ";
                    case EXPIRING -> " WHERE n.kind='VERSION_EXPIRY' AND n.due_at>#{scope.now} ";
                    case EXPIRING_SOON -> " WHERE n.kind='VERSION_EXPIRY' AND n.urgency='SOON' ";
                    case EXPIRED -> " WHERE n.kind='VERSION_EXPIRY' AND n.due_at<=#{scope.now} ";
                };
        return notices(scope)
                + "SELECT n.notice_key AS key,n.kind,n.target_id,n.detail_id,n.title,n.due_at,n.urgency,ir.notice_key IS NOT NULL AS read "
                + RECEIPTS + condition
                + """
        ORDER BY CASE n.urgency WHEN 'WITHDRAWN' THEN 0 WHEN 'LATE' THEN 1 WHEN 'SOON' THEN 2 ELSE 3 END,
                 n.due_at NULLS LAST,n.changed_at DESC,n.notice_key LIMIT #{limit} OFFSET #{offset}
        """;
    }
    /** 计数和列表使用相同授权与回执条件。 */
    public static String unread(@Param("scope") Scope scope) {
        return notices(scope) + " SELECT count(*) " + RECEIPTS + " WHERE ir.notice_key IS NULL";
    }
    /** 重新查询可见键再插入，拒绝伪造键跨空间预置已读。 */
    public static String markRead(@Param("scope") Scope scope, @Param("keys") List<String> keys) {
        String placeholders = IntStream.range(0, keys.size())
                .mapToObj(i -> "#{keys[" + i + "]}")
                .collect(Collectors.joining(","));
        return notices(scope)
                + " INSERT INTO inbox_read(workspace_id,user_id,notice_key,read_at) SELECT #{scope.workspaceId},#{scope.actorId},notice_key,#{scope.now} FROM notices WHERE notice_key IN ("
                + placeholders + ") ORDER BY notice_key ON CONFLICT DO NOTHING";
    }
}
