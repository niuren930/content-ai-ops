package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.application.port.out.file.TextIndexRepository;
import com.contentaiops.platform.domain.file.DocumentText;
import java.util.List;
import java.util.Set;
import org.apache.ibatis.annotations.*;

/** 通过已有原件与派生数据差集自动补齐新旧文件。单实例单线程运行，重复提交按版本条件拒绝。 */
@Mapper
public interface TextIndexMapper extends TextIndexRepository {
    /** 单例编解码器避免为每份附件重新加载反射元数据。 */
    final class PageJson {
        /** 仅序列化页码、偏移和置信度，正文另按受保护字段保存。 */
        private static final com.fasterxml.jackson.databind.ObjectWriter WRITER =
                new com.fasterxml.jackson.databind.ObjectMapper().writer();
        /** 无需实例。 */
        private PageJson() {}
    }
    /** 识别部署使用同一格式集合同时选择图片和旧版无文字层 PDF。 */
    @Override
    default List<Source> pending(Set<String> formats, int limit) {
        return pendingFiles(formats, limit, formats.containsAll(DocumentText.IMAGES));
    }
    /** 只扫描已登记到资产的文件，排除未确认上传、处理中的扫描和暂存制作稿。 */
    @Select(
            """
        <script>
        SELECT f.workspace_id,f.id AS file_id,f.storage_revision AS revision,f.lock_version AS version,
               f.object_key,f.mime_type AS mime,f.size_bytes,f.sha256,CASE WHEN t.status='EMPTY' THEN 1 ELSE coalesce(t.attempts,0)+1 END AS attempt
        FROM file_object f LEFT JOIN file_text_index t ON t.workspace_id=f.workspace_id AND t.file_id=f.id AND t.storage_revision=f.storage_revision
        WHERE f.lifecycle_status='ACTIVE' AND f.security_status='CLEAN' AND f.mime_type IN
        <foreach collection="formats" item="format" open="(" separator="," close=")">#{format}</foreach>
          AND (t.file_id IS NULL OR (t.status='RETRY' AND t.retry_at &lt;= now())
               <if test="ocr"> OR (f.mime_type='application/pdf' AND t.status='EMPTY' AND NOT t.ocr_attempted) </if>)
          AND EXISTS (SELECT FROM asset_file af JOIN asset a ON a.workspace_id=af.workspace_id AND a.id=af.asset_id
            WHERE af.workspace_id=f.workspace_id AND af.file_object_id=f.id AND a.status!='WITHDRAWN' AND
        """
                    + AssetMapper.HIDE_STAGING
                    + """
          ) ORDER BY f.created_at,f.id LIMIT #{limit}
        </script>
        """)
    List<Source> pendingFiles(
            @Param("formats") Set<String> formats, @Param("limit") int limit, @Param("ocr") boolean ocr);
    /** 解析在事务外，写入时以文件行锁和状态版本阻断归档、复扫和修订竞争。 */
    @Override
    default int save(Source source, DocumentText result) {
        try {
            return store(source, result, PageJson.WRITER.writeValueAsString(result.pages()));
        } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
            throw new IllegalArgumentException("无法保存扫描页定位", invalid);
        }
    }
    /** 同一原件首次成功后不再用迟到的识别响应覆盖结果。 */
    @Insert(
            """
        WITH eligible AS (
          SELECT workspace_id,id,storage_revision FROM file_object WHERE workspace_id=#{source.workspaceId} AND id=#{source.fileId}
            AND storage_revision=#{source.revision} AND lock_version=#{source.version} AND sha256=#{source.sha256}
            AND object_key=#{source.objectKey} AND mime_type=#{source.mime} AND lifecycle_status='ACTIVE' AND security_status='CLEAN'
          FOR NO KEY UPDATE
        )
        INSERT INTO file_text_index(workspace_id,file_id,storage_revision,status,body,attempts,indexed_at,retry_at,ocr_attempted,ocr_pages)
        SELECT workspace_id,id,storage_revision,#{result.status},#{result.body},#{source.attempt},now(),
               CASE WHEN CAST(#{result.status} AS text)='RETRY' THEN now()+interval '30 seconds' * #{source.attempt} END, #{result.ocrAttempted}, CAST(#{pages} AS jsonb)
        FROM eligible ON CONFLICT(workspace_id,file_id) DO UPDATE SET
          storage_revision=excluded.storage_revision,status=excluded.status,body=excluded.body,attempts=excluded.attempts,
          indexed_at=excluded.indexed_at,retry_at=excluded.retry_at,ocr_attempted=excluded.ocr_attempted,ocr_pages=excluded.ocr_pages
        WHERE file_text_index.storage_revision<>excluded.storage_revision OR
              (file_text_index.status='EMPTY' AND NOT file_text_index.ocr_attempted AND (excluded.ocr_attempted OR excluded.status='RETRY')) OR
              (file_text_index.status='RETRY' AND file_text_index.attempts<excluded.attempts)
        """)
    int store(@Param("source") Source source, @Param("result") DocumentText result, @Param("pages") String pages);
}
