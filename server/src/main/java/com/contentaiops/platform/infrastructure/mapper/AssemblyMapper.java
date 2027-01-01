package com.contentaiops.platform.infrastructure.mapper;

import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.*;

/** 部署预检只读取启用的规则身份，不提供任何跨空间业务访问入口。 */
@Mapper
public interface AssemblyMapper {
    /** 活跃依赖及仍需支持的行为版本，禁止退回默认版本。
     * @param workspaceId 用于核对前置模块是否在同一空间可用
     * @param module 扩展键
     * @param rule 规则键
     * @param behavior 必须支持的行为版本
     * @param typeCode 原始需求类型，默认绑定时为空
     * @param definition 在用字段快照，仅包含配置
     * @param qualityRule 必需质量检查键，纯覆盖时为空
     */
    record Required(
            UUID workspaceId,
            String module,
            String rule,
            int behavior,
            String typeCode,
            String qualityRule,
            String definition) {}
    /** 仅返回最新已启用模块及其仍在使用的需求、在制任务、开放清单；纯历史记录不强制加载代码。 */
    @Select(
            """
    WITH current_binding AS (
      SELECT DISTINCT ON(workspace_id,module) workspace_id,module,rule,behavior,enabled
      FROM industry_binding ORDER BY workspace_id,module,epoch DESC
    ), active AS (SELECT * FROM current_binding WHERE enabled)
    SELECT workspace_id,module,rule,behavior,NULL::text AS type_code,NULL::text AS quality_rule,NULL::text AS definition FROM active
    UNION
    SELECT b.workspace_id,b.module,b.rule,b.behavior,v.type_code,ct.definition #>> '{industry,qualityRule}',ct.definition::text
    FROM active a JOIN industry_binding b USING(workspace_id,module)
    JOIN requirement_binding x ON x.workspace_id=b.workspace_id AND x.module=b.module AND x.epoch=b.epoch
    JOIN planning_requirement_revision v ON v.workspace_id=x.workspace_id AND v.id=x.revision_id
    JOIN planning_requirement r ON r.workspace_id=v.workspace_id AND r.id=v.requirement_id
    LEFT JOIN requirement_type_revision rt ON rt.workspace_id=v.workspace_id AND rt.requirement_revision_id=v.id
    LEFT JOIN content_type_revision ct ON ct.workspace_id=rt.workspace_id AND ct.type_code=rt.type_code AND ct.revision=rt.type_revision
    WHERE (r.status='ACTIVE' AND r.current_revision_no=v.revision_no)
       OR EXISTS(SELECT 1 FROM work_order w WHERE w.workspace_id=v.workspace_id AND w.requirement_revision_id=v.id
                 AND w.status NOT IN ('CANCELLED','PUBLISHED'))
    UNION
    SELECT b.workspace_id,b.module,b.rule,b.behavior,NULL::text,NULL::text,NULL::text FROM active a JOIN industry_binding b USING(workspace_id,module)
    JOIN release_binding x ON x.workspace_id=b.workspace_id AND x.module=b.module AND x.epoch=b.epoch
    JOIN release_revision v ON v.workspace_id=x.workspace_id AND v.id=x.revision_id
    JOIN content_release r ON r.workspace_id=v.workspace_id AND r.id=v.release_id AND r.current_revision_no=v.revision_no
    WHERE r.status='OPEN'
    UNION
    SELECT b.workspace_id,b.module,b.rule,b.behavior,x.type_code,x.quality_rule,(v.content->'typeRule')::text
    FROM active a JOIN industry_binding b USING(workspace_id,module)
    JOIN industry_version x ON x.workspace_id=b.workspace_id AND x.module=b.module AND x.epoch=b.epoch
    JOIN asset_version v ON v.workspace_id=x.workspace_id AND v.id=x.version_id
    WHERE v.status IN ('DRAFT','IN_REVIEW','APPROVED','PUBLISHED')
    UNION
    SELECT a.workspace_id,a.module,a.rule,a.behavior,t.type_code,t.definition #>> '{industry,qualityRule}',t.definition::text
    FROM active a JOIN content_type_revision t ON t.workspace_id=a.workspace_id AND t.definition #>> '{industry,module}'=a.module
    WHERE t.revision=(SELECT max(s.revision) FROM content_type_revision s WHERE s.workspace_id=t.workspace_id AND s.type_code=t.type_code)
    """)
    List<Required> required();
    /** 只投影已启用模块的原有统计口径，不查询业务字段值。
     * @param module 模块键
     * @param behavior 原行为版本
     * @param policy 冻结的定义与模板 JSON
     */
    record OriginalPolicy(String module, int behavior, String policy) {}
    /** 相同键和版本不得偷换分母、维度、工具或模板，重复定义在数据库内去重。 */
    @Select(
            """
        WITH current_binding AS (
            SELECT DISTINCT ON(workspace_id,module) workspace_id,module,enabled
            FROM industry_binding ORDER BY workspace_id,module,epoch DESC
        )
        SELECT DISTINCT b.module, (entry->>'behavior')::int AS behavior,(entry->'policy')::text AS policy
        FROM industry_snapshot s CROSS JOIN LATERAL jsonb_array_elements(s.payload) entry
        JOIN current_binding b ON b.module=entry->>'module' AND b.enabled
        WHERE b.workspace_id=s.workspace_id
        """)
    List<OriginalPolicy> originalPolicies();
}
