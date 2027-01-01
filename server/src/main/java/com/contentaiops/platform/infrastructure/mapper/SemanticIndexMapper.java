package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.application.port.out.file.*;
import com.contentaiops.platform.domain.file.SemanticText;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.*;

/** 在当前正式版中按许可挑选受保护的文本，后台与前台都禁止跨版本同文复用。 */
@Mapper
public interface SemanticIndexMapper extends SemanticIndex {
    /** 正文索引与正式版本的完整关联，查询和后台共用。 */
    String JOINS =
            """
       FROM file_text_index t JOIN file_object fo ON fo.workspace_id=t.workspace_id AND fo.id=t.file_id AND fo.storage_revision=t.storage_revision
       JOIN asset_file af ON af.workspace_id=fo.workspace_id AND af.file_object_id=fo.id
       JOIN asset a ON a.workspace_id=af.workspace_id AND a.id=af.asset_id
       JOIN asset_version v ON v.workspace_id=a.workspace_id AND v.asset_id=a.id AND v.id=a.current_version_id
       JOIN asset_version_file vf ON vf.workspace_id=v.workspace_id AND vf.version_id=v.id AND vf.file_id=fo.id
       """;
    /** 非空且完整的正文才允许交给模型，语义许可不能从整理或选段用途推断。 */
    String LICENSE =
            """
        t.status='READY' AND v.content #> '{sourceLicense,purposes}' @> '["AI_EMBEDDING"]'::jsonb
        AND v.status='PUBLISHED' AND v.license_status='VERIFIED'
        AND CAST(v.publication->>'from' AS timestamptz) &lt;= now() AND CAST(v.publication->>'until' AS timestamptz)>now()
        AND CAST(v.content #>> '{sourceLicense,validFrom}' AS timestamptz) &lt;= now()
        AND CAST(v.content #>> '{sourceLicense,validUntil}' AS timestamptz)>now()
        """;
    /** 每轮一次选取。变更正文、修订或代次必须从头开始。 */
    @Override
    @Select(
            """
        <script>
        SELECT t.workspace_id,v.id AS version_id,t.file_id,t.storage_revision AS revision,t.indexed_at,
               coalesce(i.next_start,1) AS start,length(t.body) AS total,
               substring(t.body FROM coalesce(i.next_start,1) FOR ("""
                    + SemanticText.WINDOW + ")) AS \"window\" " + JOINS
                    + """
        LEFT JOIN semantic_index i ON i.workspace_id=t.workspace_id AND i.version_id=v.id AND i.file_id=t.file_id
          AND i.profile=#{settings.profile} AND i.revision=t.storage_revision AND i.indexed_at=t.indexed_at
        WHERE a.status!='WITHDRAWN' AND fo.lifecycle_status='ACTIVE' AND fo.upload_status='IMPORTED' AND fo.security_status='CLEAN'
          AND (#{ocr} OR NOT t.ocr_attempted) AND ("""
                    + AssetMapper.HIDE_STAGING + ") AND " + LICENSE
                    + """
          AND (i.file_id IS NULL OR (NOT i.ready AND (i.retry_at IS NULL OR i.retry_at &lt;= now())))
          <choose>
            <when test="work != null">
              AND t.workspace_id=#{work.workspaceId} AND v.id=#{work.versionId} AND t.file_id=#{work.fileId}
            </when>
            <otherwise>
              AND NOT EXISTS (SELECT 1 FROM embedding_call c WHERE c.workspace_id=t.workspace_id AND c.actor_id IS NULL
                AND started_at>now()-interval '1 hour' OFFSET (#{settings.hourlyLimit}-1))
            </otherwise>
          </choose>
        ORDER BY coalesce(i.next_start,1),t.indexed_at,v.id,t.file_id LIMIT 1
        </script>
        """)
    Work next(@Param("settings") EmbeddingModel.Settings settings, @Param("ocr") boolean ocr, @Param("work") Work work);
    /** 在上限以内预留一笔额度，调用超时亦计入次数。 */
    @Override
    @Insert(
            """
        INSERT INTO embedding_call(workspace_id,id,actor_id,profile,inputs)
        SELECT #{ws},gen_random_uuid(),CAST(#{actor} AS uuid),#{settings.profile},#{inputs}
        WHERE (SELECT count(*) FROM embedding_call WHERE workspace_id=#{ws}
          AND (actor_id IS NULL)=(CAST(#{actor} AS uuid) IS NULL) AND started_at>clock_timestamp()-interval '1 hour') < #{settings.hourlyLimit}
        """)
    boolean reserve(
            @Param("ws") UUID ws,
            @Param("actor") UUID actor,
            @Param("settings") EmbeddingModel.Settings settings,
            @Param("inputs") int inputs);
    /** 只在新代次或新正文时移除旧片段，由外层短事务负责切换。 */
    @Override
    default void prepare(Work work, String profile) {
        discard(work, profile);
        create(work, profile);
    }
    /** 删除旧父记录，向量由外键级联清除。 */
    @Delete(
            """
        DELETE FROM semantic_index WHERE workspace_id=#{w.workspaceId} AND version_id=#{w.versionId} AND file_id=#{w.fileId}
        AND (profile<>#{profile} OR revision<>#{w.revision} OR indexed_at<>#{w.indexedAt})
        """)
    void discard(@Param("w") Work work, @Param("profile") String profile);
    /** 同代次继续时不覆盖已有断点。 */
    @Insert(
            """
        INSERT INTO semantic_index(workspace_id,version_id,file_id,revision,indexed_at,profile,next_start,ready)
        VALUES(#{w.workspaceId},#{w.versionId},#{w.fileId},#{w.revision},#{w.indexedAt},#{profile},1,false) ON CONFLICT DO NOTHING
        """)
    void create(@Param("w") Work work, @Param("profile") String profile);
    /** 只推进与本批一致的起点，不允许旧结果覆盖其他批次。 */
    @Override
    default void store(Work work, List<Vector> vectors, int next, boolean ready) {
        if (advance(work, next, ready) != 1) throw new IllegalStateException("索引进度已变化");
        for (var chunk : vectors) insert(work, chunk.start(), array(chunk.values()));
    }
    /** 实数数组按 PostgreSQL 数组参数绑定，不拼接查询语句。 */
    static String array(float[] vector) {
        return Arrays.toString(vector).replace('[', '{').replace(']', '}');
    }
    /** 仅在所有片段同事务保存成功后才可见。 */
    @Update(
            """
        UPDATE semantic_index SET next_start=#{next},ready=#{ready},failures=0,retry_at=NULL
        WHERE workspace_id=#{w.workspaceId} AND version_id=#{w.versionId} AND file_id=#{w.fileId}
          AND revision=#{w.revision} AND indexed_at=#{w.indexedAt} AND next_start=#{w.start} AND NOT ready
        """)
    int advance(@Param("w") Work work, @Param("next") int next, @Param("ready") boolean ready);
    /** 每个位置最多一条，不保存引文。 */
    @Insert(
            """
        INSERT INTO semantic_chunk(workspace_id,version_id,file_id,start_at,embedding)
        VALUES(#{w.workspaceId},#{w.versionId},#{w.fileId},#{start},CAST(#{vector} AS real[]))
        """)
    void insert(@Param("w") Work work, @Param("start") int start, @Param("vector") String vector);
    /** 重试间隔由 30 秒逐次翻倍，最多约半小时。 */
    @Override
    @Update(
            """
        UPDATE semantic_index SET failures=failures+1,retry_at=now()+interval '30 seconds'*power(2,least(failures,6))
        WHERE workspace_id=#{w.workspaceId} AND version_id=#{w.versionId} AND file_id=#{w.fileId}
          AND revision=#{w.revision} AND indexed_at=#{w.indexedAt} AND next_start=#{w.start} AND NOT ready
        """)
    void fail(@Param("w") Work work);
    /** 主动回收已经超出时间窗的向量，查询时仍逐次复查。 */
    @Override
    @Delete(
            """
        DELETE FROM semantic_index i WHERE (workspace_id,version_id,file_id) IN (
            SELECT s.workspace_id,s.version_id,s.file_id FROM semantic_index s JOIN asset_version v ON v.workspace_id=s.workspace_id AND v.id=s.version_id
            WHERE CAST(v.publication->>'until' AS timestamptz)<=now() OR CAST(v.content #>> '{sourceLicense,validUntil}' AS timestamptz)<=now()
            LIMIT 16)
        """)
    void purge();
}
