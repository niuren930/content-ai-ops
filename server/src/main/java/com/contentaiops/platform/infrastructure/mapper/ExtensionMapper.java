package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.application.port.out.extension.ExtensionRepository;
import com.contentaiops.platform.domain.extension.CoverageBinding;
import java.time.OffsetDateTime;
import java.util.*;
import org.apache.ibatis.annotations.*;

/** 扩展和业务修订只通过当前空间的复合键关联。 */
@Mapper
public interface ExtensionMapper extends ExtensionRepository {
    /** 停用期间更换装配后，也不能使用同版本覆盖原始指标口径。 */
    @Override
    @Select(
            """
    SELECT DISTINCT (entry->>'behavior')::int AS behavior,(entry->'policy')::text AS policy
    FROM industry_snapshot s CROSS JOIN LATERAL jsonb_array_elements(s.payload) entry
    WHERE s.workspace_id=#{ws} AND entry->>'module'=#{module}
    """)
    List<OriginalPolicy> originalPolicies(@Param("ws") UUID ws, @Param("module") String module);
    /** 当前空间每个模块最新的配置。 */
    @Override
    @Select(
            """
SELECT DISTINCT ON(module) module,epoch,version,digest,rule,behavior,enabled,types::text AS types_json,changed_at FROM industry_binding WHERE workspace_id=#{ws} ORDER BY module,epoch DESC
""")
    List<Current> current(@Param("ws") UUID ws);
    /** 按类型查找曾经管理此需求的模块。 */
    @Override
    @Select(
            """
SELECT module FROM industry_binding WHERE workspace_id=#{ws} AND jsonb_exists(types,#{type}) ORDER BY epoch DESC LIMIT 1
""")
    Optional<String> owner(@Param("ws") UUID ws, @Param("type") String type);
    /** 固定配置修订，不覆盖旧记录。 */
    @Override
    @Insert(
            """
INSERT INTO industry_binding(workspace_id,module,epoch,version,digest,rule,behavior,enabled,types,actor_id,changed_at) VALUES(#{b.workspaceId},#{b.module},#{b.epoch},#{b.version},#{b.digest},#{b.rule},#{b.behavior},#{b.enabled},CAST(#{types} AS jsonb),#{actor},#{now})
""")
    void append(
            @Param("b") CoverageBinding b,
            @Param("types") String types,
            @Param("actor") UUID actor,
            @Param("now") OffsetDateTime now);
    /** 保留预检，不改变当前绑定。 */
    @Override
    @Insert(
            """
INSERT INTO industry_preview(workspace_id,id,actor_id,module,action,behavior,expected_epoch,fingerprint,expires_at) VALUES(#{row.workspaceId},#{row.id},#{row.actorId},#{row.module},#{row.action},#{row.behavior},#{row.expectedEpoch},#{row.fingerprint},#{row.expiresAt})
""")
    void save(@Param("row") Preview row);
    /** 仅本人和当前空间能确认。 */
    @Override
    @Select(
            """
SELECT workspace_id,id,actor_id,module,action,behavior,expected_epoch,fingerprint,expires_at,confirmed_epoch FROM industry_preview WHERE workspace_id=#{ws} AND actor_id=#{actor} AND id=#{id}
""")
    Optional<Preview> preview(@Param("ws") UUID ws, @Param("actor") UUID actor, @Param("id") UUID id);
    /** 确认成功前检查过期时间和一次性消费。 */
    @Override
    @Update(
            """
UPDATE industry_preview SET confirmed_epoch=#{epoch} WHERE workspace_id=#{ws} AND actor_id=#{actor} AND id=#{id} AND confirmed_epoch IS NULL AND expires_at>#{now}
""")
    int consume(
            @Param("ws") UUID ws,
            @Param("actor") UUID actor,
            @Param("id") UUID id,
            @Param("epoch") long epoch,
            @Param("now") OffsetDateTime now);
    /** 清除本空间已失效且未确认的预检。 */
    @Override
    @Delete(
            """
DELETE FROM industry_preview WHERE workspace_id=#{ws} AND confirmed_epoch IS NULL AND expires_at<=#{now}
""")
    void clean(@Param("ws") UUID ws, @Param("now") OffsetDateTime now);
    /** 需求修订和配置修订在同一事务绑定。 */
    @Override
    @Insert(
            """
INSERT INTO requirement_binding(workspace_id,revision_id,module,epoch) VALUES(#{ws},#{revision},#{module},#{epoch})
""")
    void bind(
            @Param("ws") UUID ws,
            @Param("revision") UUID revision,
            @Param("module") String module,
            @Param("epoch") long epoch);
    /** 按本计划生效修订批量获取绑定，不能逐候选读库。 */
    @Override
    @Select(
            """
SELECT x.revision_id,b.workspace_id,b.module,b.epoch,b.version,b.digest,b.rule,b.behavior FROM planning_requirement r JOIN planning_requirement_revision v ON v.workspace_id=r.workspace_id AND v.requirement_id=r.id AND v.revision_no=r.current_revision_no JOIN requirement_binding x ON x.workspace_id=v.workspace_id AND x.revision_id=v.id JOIN industry_binding b ON b.workspace_id=x.workspace_id AND b.module=x.module AND b.epoch=x.epoch WHERE r.workspace_id=#{ws} AND r.plan_id=#{plan} AND r.status='ACTIVE' ORDER BY x.revision_id
""")
    List<Linked> requirements(@Param("ws") UUID ws, @Param("plan") UUID plan);
    /** 检查在制任务的原始绑定，不追随需求的新修订。 */
    @Override
    @Select(
            """
SELECT b.workspace_id,b.module,b.epoch,b.version,b.digest,b.rule,b.behavior,b.enabled FROM requirement_binding x JOIN industry_binding b USING(workspace_id,module,epoch) WHERE x.workspace_id=#{ws} AND x.revision_id=#{revision}
""")
    Optional<CoverageBinding> order(@Param("ws") UUID ws, @Param("revision") UUID revision);
    /** 开放时复制原计划的所有生效绑定。 */
    @Override
    @Insert(
            """
INSERT INTO release_binding(workspace_id,revision_id,module,epoch) SELECT DISTINCT r.workspace_id,#{revision},x.module,x.epoch FROM planning_requirement r JOIN planning_requirement_revision v ON v.workspace_id=r.workspace_id AND v.requirement_id=r.id AND v.revision_no=r.current_revision_no JOIN requirement_binding x ON x.workspace_id=v.workspace_id AND x.revision_id=v.id WHERE r.workspace_id=#{ws} AND r.plan_id=#{plan} AND r.status='ACTIVE'
""")
    void bindRelease(@Param("ws") UUID ws, @Param("plan") UUID plan, @Param("revision") UUID revision);
    /** 领取时复核清单开放时的全部依赖。 */
    @Override
    @Select(
            """
SELECT b.workspace_id,b.module,b.epoch,b.version,b.digest,b.rule,b.behavior,b.enabled FROM release_binding x JOIN industry_binding b USING(workspace_id,module,epoch) WHERE x.workspace_id=#{ws} AND x.revision_id=#{revision}
""")
    List<CoverageBinding> release(@Param("ws") UUID ws, @Param("revision") UUID revision);
    /** 聚合本空间受影响的需求、制作单与清单，按稳定序列核对在途单据的版本。 */
    @Override
    @Select(
            """
WITH active AS (
 SELECT r.plan_id,v.id,x.module FROM planning_requirement r JOIN planning_requirement_revision v ON v.workspace_id=r.workspace_id AND v.requirement_id=r.id AND v.revision_no=r.current_revision_no
 LEFT JOIN requirement_binding x ON x.workspace_id=v.workspace_id AND x.revision_id=v.id
 WHERE r.workspace_id=#{ws} AND r.status='ACTIVE' AND (x.module=#{module} OR jsonb_exists(CAST(#{types} AS jsonb),v.type_code))
), pending AS (
 SELECT w.id,w.lock_version FROM work_order w JOIN requirement_binding b ON w.workspace_id=b.workspace_id AND w.requirement_revision_id=b.revision_id WHERE w.workspace_id=#{ws} AND b.module=#{module} AND w.status NOT IN ('CANCELLED','PUBLISHED')
)
SELECT (SELECT count(*) FROM active) AS requirements,(SELECT count(*) FROM pending) AS orders,
(SELECT count(*) FROM content_release l JOIN release_revision v ON v.workspace_id=l.workspace_id AND v.release_id=l.id AND v.revision_no=l.current_revision_no WHERE l.workspace_id=#{ws} AND l.status IN ('OPEN','DRAFT','LOCKED') AND (l.plan_id IN (SELECT plan_id FROM active) OR EXISTS(SELECT 1 FROM release_binding rb WHERE rb.workspace_id=l.workspace_id AND rb.revision_id=v.id AND rb.module=#{module}))) AS releases,
(SELECT count(*) FROM active WHERE module IS DISTINCT FROM #{module}) AS unbound,
(SELECT coalesce(string_agg(id::text||'/'||lock_version,',' ORDER BY id),'') FROM pending) AS watermark
""")
    Impact impact(@Param("ws") UUID ws, @Param("module") String module, @Param("types") String types);
}
