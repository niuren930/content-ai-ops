package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.application.port.out.file.AnswerSources;
import java.util.*;
import org.apache.ibatis.annotations.*;

/** 最多召回二十份有出处的当前正式版引文，先检查同一空间和附件的可读范围再排名。 */
@Mapper
public interface AnswerSourceMapper extends AnswerSources {
    /** 将应用端口的授权快照绑定到共用预览条件，前后台的正式版关联保持一致。 */
    String SCOPE =
            """
        <bind name="workspaceId" value="scope.workspaceId"/><bind name="actorId" value="scope.actorId"/>
        <bind name="restrictedAssets" value="scope.restrictedAssets"/><bind name="restrictedFiles" value="scope.restrictedFiles"/>
        <bind name="source" value="scope.source"/><bind name="ocr" value="scope.ocr"/><bind name="now" value="scope.now"/>
        """;
    /** 只有当前版本、许可和本人权限均成立时才产生候选。 */
    String ELIGIBLE =
            """
       SELECT a.id AS asset_id,v.id AS version_id,v.version_number,v.content->>'title' AS title,
              fo.id AS file_id,fo.original_name AS file_name,t.storage_revision AS revision,t.indexed_at,t.body,t.ocr_pages,
              (t.status='READY' AND coalesce(v.content #> '{sourceLicense,purposes}' @> '["AI_QA"]'::jsonb,false)) AS model_allowed,
              t.status='PARTIAL' AS partial
    """
                    + SemanticIndexMapper.JOINS
                    + AssetFileMapper.PREVIEW_SCOPE
                    + """
       <if test="source != null">
         AND a.id=#{source.assetId} AND v.id=#{source.versionId} AND fo.id=#{source.fileId} AND t.storage_revision=#{source.revision}
       </if>
       AND t.workspace_id=#{workspaceId} AND fo.upload_status='IMPORTED' AND t.status IN ('READY','PARTIAL')
       AND (#{ocr} OR NOT t.ocr_attempted) AND v.status='PUBLISHED' AND v.license_status='VERIFIED'
       AND CAST(v.publication->>'from' AS timestamptz) &lt;= #{now} AND CAST(v.publication->>'until' AS timestamptz) > #{now}
       AND CAST(v.content #>> '{sourceLicense,validFrom}' AS timestamptz) &lt;= #{now}
       AND CAST(v.content #>> '{sourceLicense,validUntil}' AS timestamptz) > #{now}
       <if test="restrictedAssets or restrictedFiles">AND (v.created_by=#{actorId} OR v.reviewer_id=#{actorId})</if>
    """;
    /** 父代次完全就绪才可检索，正文补建时立即停止使用原向量。 */
    String INDEXED = " AND " + SemanticIndexMapper.LICENSE
            + """
        AND EXISTS (SELECT 1 FROM semantic_index i WHERE i.workspace_id=t.workspace_id AND i.version_id=v.id
          AND i.file_id=t.file_id AND i.revision=t.storage_revision AND i.indexed_at=t.indexed_at AND i.ready AND i.profile=#{scope.settings.profile})
        """;
    /** 只检查当前范围的就绪情况，不能通过是否有其他空间向量来推断内容。 */
    @Override
    @Select("<script>" + SCOPE + "SELECT EXISTS(" + ELIGIBLE + INDEXED + ")</script>")
    boolean available(@Param("scope") Scope scope);
    /** 字面通道优先截取词条密集处，不把相距很远的关键词拼成一句。 */
    @Override
    @Select(
            "<script>" + SCOPE
                    + """
    WITH terms(term) AS (VALUES <foreach collection="terms" item="term" separator=",">(CAST(#{term} AS text))</foreach>),
    eligible AS ("""
                    + ELIGIBLE
                    + """
       AND (<foreach collection="terms" item="term" separator=" OR ">lower(t.body) LIKE '%' || replace(replace(replace(#{term},'!','!!'),'%','!%'),'_','!_') || '%' ESCAPE '!'</foreach>)
    ), ranked AS (
       SELECT e.*,best.pos,best.score FROM eligible e CROSS JOIN LATERAL (
          SELECT p.pos,sum(length(q.term)) AS score
          FROM (SELECT DISTINCT strpos(lower(e.body),term) AS pos FROM terms) p
          JOIN terms q ON strpos(lower(substring(e.body FROM greatest(1,p.pos-72) FOR 240)),q.term)>0
          WHERE p.pos>0 GROUP BY p.pos HAVING count(*)>=#{minimum}
          ORDER BY score DESC,p.pos LIMIT 1
       ) best ORDER BY best.score DESC,e.version_id,e.file_id LIMIT 20
    )
    SELECT r.asset_id,r.version_id,r.version_number,r.title,r.file_id,r.file_name,r.revision,r.indexed_at,
           greatest(1,r.pos-72) AS start,substring(r.body FROM greatest(1,r.pos-72) FOR 240) AS quote,
           recognized.page AS ocr_page,recognized.confidence AS ocr_confidence,r.model_allowed,r.partial
    FROM ranked r LEFT JOIN LATERAL (
        SELECT p.page,p.confidence FROM jsonb_to_recordset(r.ocr_pages) AS p(page int,start int,confidence int)
        WHERE p.start &lt;= r.pos ORDER BY p.start DESC LIMIT 1
    ) recognized ON true ORDER BY r.score DESC,r.version_id,r.file_id
    </script>
    """)
    List<Source> find(@Param("scope") Scope scope, @Param("terms") List<String> terms, @Param("minimum") int minimum);
    /** 使用参数化数组，不把向量写进语句。 */
    @Override
    default List<Source> similar(Scope scope, float[] vector) {
        return ranked(scope, SemanticIndexMapper.array(vector));
    }
    /** 通过已授权候选再计算余弦，按片段起点还原实际原文，按匹配起点标注扫描页。 */
    @Select(
            "<script>" + SCOPE + "WITH eligible AS MATERIALIZED (" + ELIGIBLE + INDEXED
                    + """
        ), ranked AS (
           SELECT e.*,c.start_at,sim.score FROM eligible e JOIN semantic_chunk c
             ON c.workspace_id=#{workspaceId} AND c.version_id=e.version_id AND c.file_id=e.file_id
             CROSS JOIN LATERAL (SELECT sum(x::double precision*y) AS score FROM unnest(c.embedding,CAST(#{vector} AS real[])) pair(x,y)) sim
           WHERE sim.score>=#{scope.settings.threshold} AND cardinality(c.embedding)=cardinality(CAST(#{vector} AS real[]))
           ORDER BY sim.score DESC,e.version_id,e.file_id,c.start_at LIMIT 30
        )
        SELECT r.asset_id,r.version_id,r.version_number,r.title,r.file_id,r.file_name,r.revision,r.indexed_at,
               r.start_at AS start,substring(r.body FROM r.start_at FOR 240) AS quote,
               recognized.page AS ocr_page,recognized.confidence AS ocr_confidence,r.model_allowed,r.partial
        FROM ranked r LEFT JOIN LATERAL (
           SELECT p.page,p.confidence FROM jsonb_to_recordset(r.ocr_pages) AS p(page int,start int,confidence int)
           WHERE p.start &lt;= r.start_at ORDER BY p.start DESC LIMIT 1
        ) recognized ON true ORDER BY r.score DESC,r.version_id,r.file_id,r.start_at
        </script>
        """)
    List<Source> ranked(@Param("scope") Scope scope, @Param("vector") String vector);
    /** 在空间锁内预留独立的问答额度。 */
    @Override
    @Select(
            "SELECT count(*) FROM knowledge_answer WHERE workspace_id=#{ws} AND started_at>clock_timestamp()-interval '1 hour'")
    long recent(@Param("ws") UUID ws);
    /** 运行开始不保存问题或资料内容。 */
    @Override
    @Insert(
            "INSERT INTO knowledge_answer(workspace_id,id,actor_id,model,endpoint,prompt_version,token_limit,trace_id) VALUES(#{ws},#{id},#{actor},#{model},#{endpoint},'answer-v1',#{tokenLimit},#{trace})")
    void begin(
            @Param("ws") UUID ws,
            @Param("actor") UUID actor,
            @Param("id") UUID id,
            @Param("model") String model,
            @Param("endpoint") String endpoint,
            @Param("tokenLimit") int tokenLimit,
            @Param("trace") String trace);
    /** 参数绑定仅取定位字段，禁止原句和标题进入运行记录。 */
    @Override
    @Update(
            """
       <script>UPDATE knowledge_answer SET status=#{status},selected=#{selected},sources=jsonb_build_array(
       <foreach collection="candidates" item="item" separator=",">
         jsonb_build_object('assetId',#{item.assetId},'versionId',#{item.versionId},'fileId',#{item.fileId},'revision',#{item.revision},
            'indexedAt',CAST(#{item.indexedAt} AS timestamptz),'start',#{item.start},'length',#{item.quoteLength})
       </foreach>) WHERE workspace_id=#{ws} AND id=#{id} AND status='STARTED'</script>
       """)
    void finish(
            @Param("ws") UUID ws,
            @Param("id") UUID id,
            @Param("status") String status,
            @Param("candidates") List<Source> candidates,
            @Param("selected") Integer selected);
}
