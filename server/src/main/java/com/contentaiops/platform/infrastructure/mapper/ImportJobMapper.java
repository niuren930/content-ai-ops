package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.infrastructure.persistence.entity.ImportJobRow;
import com.contentaiops.platform.infrastructure.persistence.entity.ImportRowRow;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ImportJobMapper {
    String JOB_COLUMNS = "id, workspace_id, batch_id, status, original_name, source_size_bytes, source_sha256, "
            + "headers_json::text AS headers_json, mapping_json::text AS mapping_json, total_rows, created_count, "
            + "appended_count, linked_count, skipped_count, pending_evidence_count, failed_count, created_by, "
            + "created_at, confirmed_by, confirmed_at, updated_at, lock_version ";
    String ROW_COLUMNS =
            "id, workspace_id, import_job_id, row_no, external_key, raw_data::text AS raw_data_json, title, "
                    + "type_code, file_key, scenario_code, tags_json::text AS tags_json, source_label, license_ref, "
                    + "valid_from_raw, valid_to_raw, valid_from, valid_until, upload_job_id, file_object_id, matched_file_name, "
                    + "duplicate_candidates_json::text AS duplicate_candidates_json, missing_fields_json::text AS missing_fields_json, "
                    + "missing_evidence_json::text AS missing_evidence_json, validation_code, validation_message, suggested_action, "
                    + "suggested_result, suggested_asset_id, chosen_action, target_asset_id, previous_version_id, result_status, "
                    + "result_code, result_message, result_asset_id, result_version_id, result_file_id, created_at, updated_at ";

    /** 创建导入任务。 */
    @Insert(
            """
            INSERT INTO import_job (
                id, workspace_id, batch_id, status, original_name, source_size_bytes, source_sha256,
                headers_json, mapping_json, total_rows, created_count, appended_count, linked_count,
                skipped_count, pending_evidence_count, failed_count, created_by, created_at,
                confirmed_by, confirmed_at, updated_at, lock_version
            ) VALUES (
                #{id}, #{workspaceId}, #{batchId}, #{status}, #{originalName}, #{sourceSizeBytes}, #{sourceSha256},
                CAST(#{headersJson} AS jsonb), CAST(#{mappingJson} AS jsonb), #{totalRows}, #{createdCount},
                #{appendedCount}, #{linkedCount}, #{skippedCount}, #{pendingEvidenceCount}, #{failedCount},
                #{createdBy}, #{createdAt}, #{confirmedBy}, #{confirmedAt}, #{updatedAt}, #{lockVersion}
            )
            """)
    int insertJob(ImportJobRow row);

    /** 按有限批次写入预览行，JSON 字段保持与单行登记一致的类型。 */
    @Insert(
            """
            <script>
            INSERT INTO import_row (
                id, workspace_id, import_job_id, row_no, external_key, raw_data, title, type_code, file_key,
                scenario_code, tags_json, source_label, license_ref, valid_from_raw, valid_to_raw, valid_from,
                valid_until, upload_job_id, file_object_id, matched_file_name, duplicate_candidates_json,
                missing_fields_json, missing_evidence_json, validation_code, validation_message, suggested_action,
                suggested_result, suggested_asset_id, chosen_action, target_asset_id, previous_version_id,
                result_status, result_code, result_message, result_asset_id, result_version_id, result_file_id,
                created_at, updated_at
            ) VALUES
            <foreach collection="rows" item="row" separator=",">
            (
                #{row.id}, #{row.workspaceId}, #{row.importJobId}, #{row.rowNo}, #{row.externalKey}, CAST(#{row.rawDataJson} AS jsonb),
                #{row.title}, #{row.typeCode}, #{row.fileKey}, #{row.scenarioCode}, CAST(#{row.tagsJson} AS jsonb), #{row.sourceLabel},
                #{row.licenseRef}, #{row.validFromRaw}, #{row.validToRaw}, #{row.validFrom}, #{row.validUntil}, #{row.uploadJobId},
                #{row.fileObjectId}, #{row.matchedFileName}, CAST(#{row.duplicateCandidatesJson} AS jsonb),
                CAST(#{row.missingFieldsJson} AS jsonb), CAST(#{row.missingEvidenceJson} AS jsonb), #{row.validationCode},
                #{row.validationMessage}, #{row.suggestedAction}, #{row.suggestedResult}, #{row.suggestedAssetId}, #{row.chosenAction},
                #{row.targetAssetId}, #{row.previousVersionId}, #{row.resultStatus}, #{row.resultCode}, #{row.resultMessage},
                #{row.resultAssetId}, #{row.resultVersionId}, #{row.resultFileId}, #{row.createdAt}, #{row.updatedAt}
            )
            </foreach>
            </script>
            """)
    int insertRows(@Param("rows") List<ImportRowRow> rows);

    /** 按工作空间与任务 ID 查询导入任务。 */
    @Select(
            """
            SELECT
            """
                    + JOB_COLUMNS
                    + """
            FROM import_job
            WHERE workspace_id = #{workspaceId} AND id = #{importJobId}
            """)
    ImportJobRow findJob(@Param("workspaceId") UUID workspaceId, @Param("importJobId") UUID importJobId);

    /** 按工作空间与任务 ID 查询并锁定导入任务行。 */
    @Select(
            """
            SELECT
            """
                    + JOB_COLUMNS
                    + """
            FROM import_job
            WHERE workspace_id = #{workspaceId} AND id = #{importJobId}
            FOR UPDATE
            """)
    ImportJobRow lockJob(@Param("workspaceId") UUID workspaceId, @Param("importJobId") UUID importJobId);

    /** 按创建人、批次与状态分页查询导入任务。 */
    @Select(
            """
            <script>
            SELECT
            """
                    + JOB_COLUMNS
                    + """
            FROM import_job
            WHERE workspace_id = #{workspaceId}
              <if test="createdBy != null">AND created_by = #{createdBy}</if>
              <if test="batchId != null">AND batch_id = #{batchId}</if>
              <if test="status != null">AND status = CAST(#{status} AS text)</if>
            ORDER BY created_at DESC, id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<ImportJobRow> listJobs(
            @Param("workspaceId") UUID workspaceId,
            @Param("createdBy") UUID createdBy,
            @Param("batchId") UUID batchId,
            @Param("status") String status,
            @Param("offset") long offset,
            @Param("limit") int limit);

    /** 按原始行号顺序查询导入任务的逐行记录。 */
    @Select(
            """
            SELECT
            """
                    + ROW_COLUMNS
                    + """
            FROM import_row
            WHERE workspace_id = #{workspaceId} AND import_job_id = #{importJobId}
            ORDER BY row_no ASC
            """)
    List<ImportRowRow> findRows(@Param("workspaceId") UUID workspaceId, @Param("importJobId") UUID importJobId);

    /** 以乐观锁更新导入任务状态与对账汇总。 */
    @Update(
            """
            UPDATE import_job
            SET status = #{status},
                created_count = #{createdCount},
                appended_count = #{appendedCount},
                linked_count = #{linkedCount},
                skipped_count = #{skippedCount},
                pending_evidence_count = #{pendingEvidenceCount},
                failed_count = #{failedCount},
                confirmed_by = #{confirmedBy},
                confirmed_at = #{confirmedAt},
                updated_at = #{updatedAt},
                lock_version = #{lockVersion}
            WHERE workspace_id = #{workspaceId}
              AND id = #{id}
              AND lock_version = #{lockVersion} - 1
            """)
    int updateJob(ImportJobRow row);

    /** 写入单行确认选择与结果对象。 */
    @Update(
            """
            UPDATE import_row
            SET chosen_action = #{chosenAction},
                target_asset_id = #{targetAssetId},
                previous_version_id = #{previousVersionId},
                result_status = #{resultStatus},
                result_code = #{resultCode},
                result_message = #{resultMessage},
                result_asset_id = #{resultAssetId},
                result_version_id = #{resultVersionId},
                result_file_id = #{resultFileId},
                updated_at = #{updatedAt}
            WHERE workspace_id = #{workspaceId}
              AND import_job_id = #{importJobId}
              AND id = #{id}
            """)
    int updateRow(ImportRowRow row);
}
