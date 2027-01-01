package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.application.port.out.asset.MetadataGenerator;
import com.contentaiops.platform.application.port.out.asset.MetadataRuns;
import com.contentaiops.platform.domain.asset.MetadataAdvice;
import java.util.*;
import org.apache.ibatis.annotations.*;

/** 查询和记录都在本空间内完成，只有现存的版本附件可提供整理输入。 */
@Mapper
public interface MetadataRunMapper extends MetadataRuns {
    /** 仅取完整的 READY 索引。关闭 OCR 时已识别的正文同样不可用于模型。 */
    @Override
    @Select(
            """
        SELECT t.storage_revision AS revision,t.indexed_at,left(t.body,#{limit}) AS body,
               char_length(t.body)>#{limit} AS truncated
          FROM asset_version v JOIN asset_version_file vf ON vf.workspace_id=v.workspace_id AND vf.version_id=v.id
          JOIN asset_file af ON af.workspace_id=v.workspace_id AND af.asset_id=v.asset_id AND af.file_object_id=vf.file_id
          JOIN file_object f ON f.workspace_id=v.workspace_id AND f.id=vf.file_id
          JOIN file_text_index t ON t.workspace_id=f.workspace_id AND t.file_id=f.id AND t.storage_revision=f.storage_revision
         WHERE v.workspace_id=#{ws} AND v.asset_id=#{asset} AND v.id=#{version} AND vf.file_id=#{file}
           AND f.lifecycle_status='ACTIVE' AND f.upload_status='IMPORTED' AND f.security_status='CLEAN'
           AND t.status='READY' AND (#{ocr} OR NOT t.ocr_attempted)
        """)
    Source source(
            @Param("ws") UUID ws,
            @Param("asset") UUID asset,
            @Param("version") UUID version,
            @Param("file") UUID file,
            @Param("ocr") boolean ocr,
            @Param("limit") int limit);
    /** 计量滚动窗口中的全部调用，超时和异常保留用量。 */
    @Override
    @Select(
            "SELECT count(*) FROM metadata_suggestion WHERE workspace_id=#{ws} AND started_at>clock_timestamp()-interval '1 hour'")
    long recent(@Param("ws") UUID ws);
    /** 首次登记只保存任务元数据，不记录模型提示或原文。 */
    @Override
    @Insert(
            """
        INSERT INTO metadata_suggestion(workspace_id,id,actor_id,asset_id,version_id,file_id,storage_revision,source_version,indexed_at,
           engine,model,endpoint,prompt_version,input_chars,token_limit,trace_id)
        VALUES (#{ws},#{id},#{actor},#{asset},#{origin.versionId},#{origin.fileId},#{origin.revision},#{origin.sourceVersion},#{origin.indexedAt},
           #{settings.engine},#{settings.model},#{settings.endpoint},'metadata-v1',#{chars},#{settings.tokenLimit},#{trace})
        """)
    void begin(
            @Param("ws") UUID ws,
            @Param("id") UUID id,
            @Param("actor") UUID actor,
            @Param("asset") UUID asset,
            @Param("origin") Origin origin,
            @Param("settings") MetadataGenerator.Settings settings,
            @Param("chars") int chars,
            @Param("trace") String trace);
    /** 异常不改变已完成的运行。 */
    @Override
    @Update("UPDATE metadata_suggestion SET status='FAILED' WHERE workspace_id=#{ws} AND id=#{id} AND status='STARTED'")
    void fail(@Param("ws") UUID ws, @Param("id") UUID id);
    /** 只保存原文位置与置信度。 */
    @Override
    @Update(
            """
        <script>UPDATE metadata_suggestion SET status='SUCCEEDED', evidence=jsonb_build_array(
        <foreach collection="evidence" item="item" separator=",">
        jsonb_build_object('field',CAST(#{item.field} AS text),'start',CAST(#{item.start} AS int),'length',CAST(#{item.length} AS int),'confidence',CAST(#{item.confidence} AS int))
        </foreach>) WHERE workspace_id=#{ws} AND id=#{id} AND status='STARTED'</script>
        """)
    void success(@Param("ws") UUID ws, @Param("id") UUID id, @Param("evidence") List<MetadataAdvice.Evidence> evidence);
    /** 在登记新稿时再次校验所属人，并锁定尚未使用的记录。 */
    @Override
    @Select(
            """
        SELECT version_id,file_id,storage_revision AS revision,indexed_at,source_version FROM metadata_suggestion
        WHERE workspace_id=#{ws} AND id=#{id} AND actor_id=#{actor} AND asset_id=#{asset} AND status='SUCCEEDED'
        AND adopted_version_id IS NULL FOR UPDATE
        """)
    Origin origin(@Param("ws") UUID ws, @Param("id") UUID id, @Param("actor") UUID actor, @Param("asset") UUID asset);
    /** 新版本已登记后才写入关联。 */
    @Override
    @Update(
            """
        UPDATE metadata_suggestion SET adopted_version_id=#{version} WHERE workspace_id=#{ws} AND id=#{id} AND actor_id=#{actor}
        AND asset_id=#{asset} AND status='SUCCEEDED' AND adopted_version_id IS NULL
        """)
    int adopt(
            @Param("ws") UUID ws,
            @Param("id") UUID id,
            @Param("actor") UUID actor,
            @Param("asset") UUID asset,
            @Param("version") UUID version);
}
