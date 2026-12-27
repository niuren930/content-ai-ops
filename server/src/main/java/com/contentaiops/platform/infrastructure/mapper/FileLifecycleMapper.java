package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.application.port.out.file.FileReadScope;
import java.time.OffsetDateTime;
import java.util.*;
import org.apache.ibatis.annotations.*;

/** 文件生命周期和完整引用保护查询，所有条件限定同一空间。 */
@Mapper
public interface FileLifecycleMapper {
    /** 普通附件按读取范围授权；暂存附件须属于当前制作人，旧上传身份不能替代当前归属。 */
    String VISIBLE =
            """
        (#{scope.operator}
         OR EXISTS (
           SELECT 1 FROM asset_file af JOIN asset a ON a.workspace_id=af.workspace_id AND a.id=af.asset_id
           WHERE af.workspace_id=fo.workspace_id AND af.file_object_id=fo.id AND a.status!='WITHDRAWN'
             AND (af.created_by=CAST(#{scope.actorId} AS text)
                  OR #{scope.broadRead}
                  OR EXISTS(SELECT 1 FROM asset_version_file vf JOIN asset_version v ON v.workspace_id=vf.workspace_id AND v.id=vf.version_id
                     WHERE vf.workspace_id=af.workspace_id AND vf.file_id=af.file_object_id AND v.asset_id=af.asset_id
                       AND v.status!='WITHDRAWN' AND v.license_status NOT IN ('DENIED','REVOKED')
                       AND (v.created_by=#{scope.actorId} OR v.reviewer_id=#{scope.actorId})))
             AND (NOT EXISTS(SELECT 1 FROM work_order wo WHERE wo.workspace_id=a.workspace_id AND wo.staging_asset_id=a.id
                      AND NOT (wo.path IN ('CREATE','SOURCE') AND wo.status='PUBLISHED'))
                  OR a.created_by=CAST(#{scope.actorId} AS text)))
         OR EXISTS(SELECT 1 FROM upload_job uj WHERE uj.workspace_id=fo.workspace_id AND uj.file_object_id=fo.id AND uj.created_by=#{scope.actorId}
             AND NOT EXISTS(SELECT 1 FROM work_order wo WHERE wo.workspace_id=uj.workspace_id AND wo.staging_asset_id=uj.result_asset_id
                 AND NOT (wo.path IN ('CREATE','SOURCE') AND wo.status='PUBLISHED')
                 AND wo.assignee_id IS DISTINCT FROM #{scope.actorId}))
         OR (#{scope.broadRead} AND NOT EXISTS(SELECT 1 FROM asset_file af WHERE af.workspace_id=fo.workspace_id AND af.file_object_id=fo.id)))
        """;
    /** 分页和单项使用同一个合法关联条件，防止广泛读取旁路暂存隔离。 */
    @Select(
            "<script>SELECT fo.id FROM file_object fo WHERE fo.workspace_id=#{workspaceId} AND " + VISIBLE
                    + "<if test='status != null'> AND fo.lifecycle_status=#{status}</if> ORDER BY fo.created_at DESC,fo.id DESC LIMIT #{limit} OFFSET #{offset}</script>")
    List<UUID> list(
            @Param("workspaceId") UUID workspaceId,
            @Param("scope") FileReadScope scope,
            @Param("status") String status,
            @Param("offset") long offset,
            @Param("limit") int limit);
    /** 单项检查不会因只读角色组合而绕过暂存文件范围。 */
    @Select("SELECT EXISTS(SELECT 1 FROM file_object fo WHERE fo.workspace_id=#{workspaceId} AND fo.id=#{fileId} AND "
            + VISIBLE + ")")
    boolean visibleTo(
            @Param("workspaceId") UUID workspaceId, @Param("fileId") UUID fileId, @Param("scope") FileReadScope scope);
    /** 广泛读取角色不扩大写入；任何他人复用记录都会阻止受限成员改动共享文件。 */
    @Select(
            "SELECT (EXISTS(SELECT 1 FROM upload_job WHERE workspace_id=#{workspaceId} AND file_object_id=#{fileId} AND created_by=#{actorId}) OR EXISTS(SELECT 1 FROM asset_file WHERE workspace_id=#{workspaceId} AND file_object_id=#{fileId} AND created_by=CAST(#{actorId} AS text))) AND NOT EXISTS(SELECT 1 FROM upload_job WHERE workspace_id=#{workspaceId} AND file_object_id=#{fileId} AND created_by!=#{actorId}) AND NOT EXISTS(SELECT 1 FROM asset_file af JOIN asset a ON a.workspace_id=af.workspace_id AND a.id=af.asset_id WHERE af.workspace_id=#{workspaceId} AND af.file_object_id=#{fileId} AND (af.created_by!=CAST(#{actorId} AS text) OR a.status!='DRAFT' OR a.created_by IS DISTINCT FROM CAST(#{actorId} AS text)))")
    boolean exclusivelyOwnedBy(
            @Param("workspaceId") UUID workspaceId, @Param("fileId") UUID fileId, @Param("actorId") UUID actorId);
    /** 空间锁之后取得文件行锁，与安全扫描的并发版本一致。 */
    @Select("SELECT id FROM file_object WHERE workspace_id=#{workspaceId} AND id=#{fileId} FOR UPDATE")
    UUID lock(@Param("workspaceId") UUID workspaceId, @Param("fileId") UUID fileId);
    /** 归档保护冻结版本、清单、反馈和稿件；物理清理额外保护全部引用和审计。 */
    @Select(
            """
        <script>
        SELECT 'ASSET_VERSION' WHERE EXISTS(SELECT 1 FROM asset_version_file WHERE workspace_id=#{workspaceId} AND file_id=#{fileId})
        UNION ALL SELECT 'DELIVERABLE' WHERE EXISTS(SELECT 1 FROM deliverable_version WHERE workspace_id=#{workspaceId} AND file_ids @> jsonb_build_array(CAST(#{fileId} AS text)))
        UNION ALL SELECT 'RELEASE' WHERE EXISTS(SELECT 1 FROM release_item ri JOIN asset_version_file vf ON vf.workspace_id=ri.workspace_id AND vf.version_id=ri.asset_version_id WHERE ri.workspace_id=#{workspaceId} AND vf.file_id=#{fileId})
        UNION ALL SELECT 'FEEDBACK' WHERE EXISTS(SELECT 1 FROM feedback f JOIN asset_version_file vf ON vf.workspace_id=f.workspace_id AND vf.version_id=f.asset_version_id WHERE f.workspace_id=#{workspaceId} AND vf.file_id=#{fileId})
        <if test='physical'>
        UNION ALL SELECT 'ASSET_LINK' WHERE EXISTS(SELECT 1 FROM asset_file WHERE workspace_id=#{workspaceId} AND file_object_id=#{fileId})
        UNION ALL SELECT 'UPLOAD_JOB' WHERE EXISTS(SELECT 1 FROM upload_job WHERE workspace_id=#{workspaceId} AND (file_object_id=#{fileId} OR duplicate_file_id=#{fileId}))
        UNION ALL SELECT 'IMPORT_ROW' WHERE EXISTS(SELECT 1 FROM import_row WHERE workspace_id=#{workspaceId} AND (file_object_id=#{fileId} OR result_file_id=#{fileId}))
        UNION ALL SELECT 'CLAIM_ACCESS' WHERE EXISTS(SELECT 1 FROM claim_access_event WHERE workspace_id=#{workspaceId} AND file_id=#{fileId})
        UNION ALL SELECT 'AUDIT' WHERE EXISTS(SELECT 1 FROM audit_event WHERE workspace_id=#{workspaceId} AND object_id=#{fileId})
        UNION ALL SELECT 'PROCESSING_TASK' WHERE EXISTS(SELECT 1 FROM file_processing_task WHERE workspace_id=#{workspaceId} AND file_object_id=#{fileId})
        UNION ALL SELECT 'OUTBOX' WHERE EXISTS(SELECT 1 FROM outbox_event WHERE workspace_id=#{workspaceId} AND aggregate_id=#{fileId})
        </if>
        </script>
        """)
    List<String> references(
            @Param("workspaceId") UUID workspaceId, @Param("fileId") UUID fileId, @Param("physical") boolean physical);
    /** 最近归档时间用于保留期，恢复时不清除。 */
    @Select("SELECT archived_at FROM file_object WHERE workspace_id=#{workspaceId} AND id=#{fileId}")
    OffsetDateTime archivedAt(@Param("workspaceId") UUID workspaceId, @Param("fileId") UUID fileId);
    /** 生命周期与安全状态共用文件版本，旧请求不覆盖新状态。 */
    @Update(
            "UPDATE file_object SET lifecycle_status=#{status},lifecycle_reason=#{reason},archived_at=CASE WHEN #{status}='ARCHIVED' THEN #{now} ELSE archived_at END,deleted_at=CASE WHEN #{status}='DELETED' THEN #{now} ELSE deleted_at END,updated_at=#{now},lock_version=lock_version+1 WHERE workspace_id=#{workspaceId} AND id=#{fileId} AND lock_version=#{version}")
    int update(
            @Param("workspaceId") UUID workspaceId,
            @Param("fileId") UUID fileId,
            @Param("status") String status,
            @Param("reason") String reason,
            @Param("now") OffsetDateTime now,
            @Param("version") long version);
    /** 保存策略的数据库投影。 */
    record PolicyRow(int minimumRetentionDays, boolean physicalDeletionEnabled, long lockVersion) {}
    /** 查询当前空间策略，未配置使用领域默认值。 */
    @Select(
            "SELECT minimum_retention_days,physical_deletion_enabled,lock_version FROM workspace_file_retention WHERE workspace_id=#{workspaceId}")
    PolicyRow policy(@Param("workspaceId") UUID workspaceId);
    /** 调用者已取得空间锁并校验版本。 */
    @Insert(
            "INSERT INTO workspace_file_retention(workspace_id,minimum_retention_days,physical_deletion_enabled,lock_version,updated_by,updated_at) VALUES(#{workspaceId},#{days},#{enabled},#{version},#{actorId},clock_timestamp()) ON CONFLICT(workspace_id) DO UPDATE SET minimum_retention_days=excluded.minimum_retention_days,physical_deletion_enabled=excluded.physical_deletion_enabled,lock_version=excluded.lock_version,updated_by=excluded.updated_by,updated_at=excluded.updated_at")
    void savePolicy(
            @Param("workspaceId") UUID workspaceId,
            @Param("actorId") UUID actorId,
            @Param("days") int days,
            @Param("enabled") boolean enabled,
            @Param("version") long version);
}
