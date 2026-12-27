package com.contentaiops.platform.infrastructure.mapper;

import java.util.*;
import org.apache.ibatis.annotations.*;

/** 空间上传配置查询和写入。 */
@Mapper
public interface WorkspaceUploadPolicyMapper {
    /** 配置投影中的白名单为逗号分隔的受控扩展名。 */
    class Row {
        /** 受控扩展名白名单，以逗号分隔。 */
        public String extensions;
        /** 单文件字节数上限。 */
        public long maxFileSizeBytes;
        /** 去重后空间存储配额，单位为字节。 */
        public long workspaceQuotaBytes;
        /** 空间限制并发版本。 */
        public long lockVersion;
    }
    /** 查询当前空间配置。 */
    @Select(
            "SELECT extensions,max_file_size_bytes,workspace_quota_bytes,lock_version FROM workspace_upload_policy WHERE workspace_id=#{workspaceId}")
    Row find(@Param("workspaceId") UUID workspaceId);
    /** 调用方已锁空间，首次保存与后续覆盖均写入审计身份和 UTC 更新时间。 */
    @Insert(
            "INSERT INTO workspace_upload_policy(workspace_id,extensions,max_file_size_bytes,workspace_quota_bytes,lock_version,updated_by,updated_at) VALUES(#{workspaceId},#{extensions},#{max},#{quota},#{version},#{actorId},clock_timestamp()) ON CONFLICT(workspace_id) DO UPDATE SET extensions=excluded.extensions,max_file_size_bytes=excluded.max_file_size_bytes,workspace_quota_bytes=excluded.workspace_quota_bytes,lock_version=excluded.lock_version,updated_by=excluded.updated_by,updated_at=excluded.updated_at")
    void save(
            @Param("workspaceId") UUID workspaceId,
            @Param("actorId") UUID actorId,
            @Param("extensions") String extensions,
            @Param("max") long max,
            @Param("quota") long quota,
            @Param("version") long version);
}
