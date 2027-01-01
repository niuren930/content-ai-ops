package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.application.port.out.extension.QualityRepository;
import java.util.*;
import org.apache.ibatis.annotations.*;

/** 所有行业证据均按空间和业务标识共同定位。 */
@Mapper
public interface QualityMapper extends QualityRepository {
    /** 版本首次登记绑定到原配置。 */
    @Override
    @Insert(
            """
INSERT INTO industry_version(workspace_id,asset_id,version_id,type_code,module,epoch,quality_rule) VALUES(#{ws},#{asset},#{version},#{code},#{module},#{epoch},#{rule})
""")
    void bind(
            @Param("ws") UUID ws,
            @Param("asset") UUID asset,
            @Param("version") UUID version,
            @Param("code") String code,
            @Param("module") String module,
            @Param("epoch") long epoch,
            @Param("rule") String rule);
    /** 识别已属于行业的资产，即使未传前置版本也不允许改成其他类型。 */
    @Override
    @Select("""
SELECT type_code FROM industry_version WHERE workspace_id=#{ws} AND asset_id=#{asset} LIMIT 1
""")
    Optional<String> ownedType(@Param("ws") UUID ws, @Param("asset") UUID asset);
    /** 同批次只按类型冻结一次。 */
    @Override
    @Insert(
            """
INSERT INTO industry_import(workspace_id,job_id,type_code,module,epoch) VALUES(#{ws},#{job},#{code},#{module},#{epoch})
""")
    void capture(
            @Param("ws") UUID ws,
            @Param("job") UUID job,
            @Param("code") String code,
            @Param("module") String module,
            @Param("epoch") long epoch);
    /** 批量读取导入预览的配置代次。 */
    @Override
    @Select("""
SELECT type_code,epoch FROM industry_import WHERE workspace_id=#{ws} AND job_id=#{job}
""")
    List<Selection> selections(@Param("ws") UUID ws, @Param("job") UUID job);
    /** 保存不可变稿件的补充字段。 */
    @Override
    @Insert(
            """
INSERT INTO industry_delivery(workspace_id,deliverable_id,fields) VALUES(#{ws},#{id},CAST(#{fields} AS jsonb))
""")
    void delivery(@Param("ws") UUID ws, @Param("id") UUID id, @Param("fields") String fields);
    /** 记录本次检查的业务决定与证据。 */
    @Override
    @Insert(
            """
INSERT INTO industry_check(workspace_id,id,version_id,deliverable_id,module,epoch,rule,action,actor_id,checked_at,input_digest,module_digest,findings) VALUES(#{entry.workspaceId},#{entry.id},#{entry.versionId},#{entry.deliverableId},#{entry.module},#{entry.epoch},#{entry.rule},#{entry.action},#{entry.actorId},#{entry.checkedAt},#{entry.inputDigest},#{entry.moduleDigest},CAST(#{entry.findings} AS jsonb))
""")
    void record(@Param("entry") Check entry);
    /** 仅在原版本读取授权通过后查询检查结果。 */
    @Override
    @Select(
            """
SELECT workspace_id,id,version_id,deliverable_id,module,epoch,rule,action,actor_id,checked_at,input_digest,module_digest,findings::text FROM industry_check WHERE workspace_id=#{ws} AND version_id=#{version} ORDER BY checked_at,id
""")
    List<Check> history(@Param("ws") UUID ws, @Param("version") UUID version);
    /** 使用空间与制作单共同限定稿件，避免按稿件逐条读取。 */
    @Override
    @Select(
            """
    SELECT c.workspace_id,c.id,c.version_id,c.deliverable_id,c.module,c.epoch,c.rule,c.action,c.actor_id,
           c.checked_at,c.input_digest,c.module_digest,c.findings::text
    FROM industry_check c JOIN deliverable_version d ON d.workspace_id=c.workspace_id AND d.id=c.deliverable_id
    WHERE c.workspace_id=#{ws} AND d.work_order_id=#{order} ORDER BY c.checked_at,c.id
    """)
    List<Check> deliveries(@Param("ws") UUID ws, @Param("order") UUID order);
}
