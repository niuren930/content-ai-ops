package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.domain.export.BusinessSection;
import org.apache.ibatis.annotations.Param;

/** 只投影允许导出的业务字段。查询形状由内部枚举固定，用户输入只作为绑定参数。 */
public final class BusinessDetailSql {
    /** 仅提供固定查询。 */
    private BusinessDetailSql() {}

    /** 由数据库编码单行 JSON，排除对象键、凭证、幂等键、原始正文文件及外部回执链接。 */
    public static String select(@Param("section") BusinessSection section) {
        String query =
                switch (section) {
                    case MEMBERS -> """
              SELECT m.user_id,u.username,u.display_name,m.status,
                ARRAY(SELECT role_code FROM membership_role WHERE workspace_id=m.workspace_id AND user_id=m.user_id ORDER BY role_code) AS roles,
                ARRAY(SELECT audience FROM membership_audience WHERE workspace_id=m.workspace_id AND user_id=m.user_id ORDER BY audience) AS audience_groups,
                ARRAY(SELECT permission FROM membership_permission_deny WHERE workspace_id=m.workspace_id AND user_id=m.user_id ORDER BY permission) AS denied_permissions
              FROM membership m JOIN user_account u ON u.id=m.user_id WHERE m.workspace_id=#{workspaceId} ORDER BY m.id
              """;
                    case ASSETS -> "SELECT a.id,a.title,a.status,a.current_version_id,a.created_at,a.updated_at FROM asset a WHERE a.workspace_id=#{workspaceId} AND "
                            + BusinessExportMapper.ASSET_SCOPE + " ORDER BY a.id";
                    case VERSIONS -> """
              SELECT v.id,v.asset_id,v.version_number,v.previous_version_id,v.status,v.license_status,
                v.content->>'title' AS title,v.content->>'typeCode' AS type_code,v.content->'tags' AS tags,
                v.created_by,v.reviewer_id,v.created_at
              FROM asset_version v JOIN asset a ON a.workspace_id=v.workspace_id AND a.id=v.asset_id
              WHERE v.workspace_id=#{workspaceId}
                AND (CAST(#{actorId} AS uuid) IS NULL OR v.created_by=#{actorId} OR v.reviewer_id=#{actorId})
                AND
              """
                            + AssetMapper.HIDE_STAGING + " ORDER BY v.asset_id,v.version_number";
                    case FILES -> "SELECT f.id,f.original_name,f.size_bytes,f.mime_type,f.sha256,f.upload_status,f.security_status,f.lifecycle_status "
                            + BusinessExportMapper.FILES
                            + " AND f.lifecycle_status='ACTIVE' ORDER BY f.created_at,f.id";
                    case PLANS -> """
              SELECT id,title,status,owner_id,purpose,audience,channel,region,timezone,use_from,use_until,preparation_deadline,revision_no
              FROM planning_plan WHERE workspace_id=#{workspaceId} ORDER BY id
              """;
                    case REQUIREMENTS -> """
              SELECT r.id,r.plan_id,r.stable_key,r.status,v.revision_no,v.title,v.type_code,v.quantity,v.required,v.deadline_at
              FROM planning_requirement r JOIN planning_requirement_revision v
                ON v.workspace_id=r.workspace_id AND v.requirement_id=r.id AND v.revision_no=r.current_revision_no
              WHERE r.workspace_id=#{workspaceId} ORDER BY r.id
              """;
                    case GAPS -> """
              SELECT id,plan_id,requirement_id,audience,status,missing_quantity,reserved_quantity,fulfilled_quantity,closed_at
              FROM gap WHERE workspace_id=#{workspaceId} ORDER BY id
              """;
                    case ORDERS -> """
              SELECT id,plan_id,requirement_id,gap_id,path,title,type_code,status,assignee_id,reviewer_id,due_at,published_at
              FROM work_order WHERE workspace_id=#{workspaceId}
              """
                            + WorkOrderMapper.READ_SCOPE + " ORDER BY id";
                    case RELEASES -> """
              SELECT r.id,r.plan_id,r.status,v.id AS revision_id,v.revision_no,v.title,v.purpose,v.audience,v.channel,v.region,v.open_from,v.open_until
              FROM content_release r JOIN release_revision v
                ON v.workspace_id=r.workspace_id AND v.release_id=r.id AND v.revision_no=r.current_revision_no
              WHERE r.workspace_id=#{workspaceId} ORDER BY r.id
              """;
                    case ITEMS -> """
              SELECT i.id,v.release_id,i.release_revision_id,i.asset_id,i.asset_version_id,i.title,i.type_code
              FROM release_item i JOIN release_revision v ON v.workspace_id=i.workspace_id AND v.id=i.release_revision_id
              JOIN content_release r ON r.workspace_id=v.workspace_id AND r.id=v.release_id AND r.current_revision_no=v.revision_no
              WHERE i.workspace_id=#{workspaceId} ORDER BY i.id
              """;
                    case CLAIMS -> """
              SELECT id,release_id,release_item_id,asset_version_id,consumer_id,status,claimed_at,invalidated_at
              FROM content_claim WHERE workspace_id=#{workspaceId} AND (CAST(#{actorId} AS uuid) IS NULL OR consumer_id=#{actorId}) ORDER BY id
              """;
                    case FEEDBACK -> """
              SELECT id,asset_id,asset_version_id,release_id,claim_id,scenario,content,reporter_id,status,resolution,created_at,closed_at
              FROM feedback WHERE workspace_id=#{workspaceId} AND (CAST(#{actorId} AS uuid) IS NULL OR reporter_id=#{actorId}) ORDER BY id
              """;
                    case AUDIT -> """
              SELECT id,actor_user_id,action,object_type,object_id,outcome,request_id,trace_id,created_at
              FROM audit_event WHERE workspace_id=#{workspaceId} ORDER BY created_at,id
              """;
                };
        return "SELECT row_to_json(detail)::text FROM (" + query + ") detail";
    }
}
