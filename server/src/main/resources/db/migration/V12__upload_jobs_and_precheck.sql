-- D2：独立上传批次、上传任务与预检结果，支撑上传与资产登记解耦、逐项状态和幂等确认。

CREATE TABLE upload_batch (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    created_by UUID NOT NULL REFERENCES user_account(id),
    created_at TIMESTAMPTZ NOT NULL,
    UNIQUE (workspace_id, id)
);

COMMENT ON TABLE upload_batch IS '上传批次：一次连续上传动作的分组标识，用于队列筛选和取消操作';
COMMENT ON COLUMN upload_batch.id IS '上传批次主键';
COMMENT ON COLUMN upload_batch.workspace_id IS '所属工作空间 ID';
COMMENT ON COLUMN upload_batch.created_by IS '创建批次的用户 ID';
COMMENT ON COLUMN upload_batch.created_at IS '创建时间（带时区）';

CREATE INDEX idx_upload_batch_workspace_created
    ON upload_batch(workspace_id, created_at DESC, id DESC);
COMMENT ON INDEX idx_upload_batch_workspace_created IS '上传批次索引：按工作空间倒序查询最近批次';

CREATE TABLE upload_job (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    batch_id UUID NOT NULL,
    status VARCHAR(32) NOT NULL CHECK (status IN (
        'READY_FOR_CONFIRM',
        'IMPORTED',
        'FAILED',
        'QUARANTINED',
        'CANCELLED'
    )),
    original_name VARCHAR(512) NOT NULL,
    size_bytes BIGINT NOT NULL DEFAULT 0 CHECK (size_bytes >= 0),
    declared_mime_type VARCHAR(255) NOT NULL DEFAULT '',
    detected_mime_type VARCHAR(255) NOT NULL DEFAULT '',
    mime_type VARCHAR(255) NOT NULL DEFAULT '',
    sha256 CHAR(64),
    file_object_id UUID,
    duplicate_file_id UUID,
    failure_code VARCHAR(64) NOT NULL DEFAULT '',
    failure_reason VARCHAR(1000) NOT NULL DEFAULT '',
    confirm_action VARCHAR(32) NOT NULL DEFAULT ''
        CHECK (confirm_action IN ('', 'CREATE_ASSET', 'APPEND_VERSION', 'LINK_EXISTING', 'SKIP')),
    result_asset_id UUID,
    result_version_id UUID,
    created_by UUID NOT NULL REFERENCES user_account(id),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    lock_version BIGINT NOT NULL DEFAULT 0 CHECK (lock_version >= 0),
    UNIQUE (workspace_id, id),
    FOREIGN KEY (workspace_id, batch_id) REFERENCES upload_batch(workspace_id, id),
    FOREIGN KEY (workspace_id, file_object_id) REFERENCES file_object(workspace_id, id),
    FOREIGN KEY (workspace_id, duplicate_file_id) REFERENCES file_object(workspace_id, id),
    FOREIGN KEY (workspace_id, result_asset_id) REFERENCES asset(workspace_id, id),
    FOREIGN KEY (workspace_id, result_version_id) REFERENCES asset_version(workspace_id, id),
    CHECK (sha256 IS NULL OR sha256 ~ '^[0-9a-f]{64}$'),
    CHECK (status <> 'READY_FOR_CONFIRM' OR file_object_id IS NOT NULL)
);

COMMENT ON TABLE upload_job IS '上传任务：单个文件从上传、预检到确认登记为资产或版本的状态与结果';
COMMENT ON COLUMN upload_job.id IS '上传任务主键';
COMMENT ON COLUMN upload_job.workspace_id IS '所属工作空间 ID';
COMMENT ON COLUMN upload_job.batch_id IS '所属上传批次 ID';
COMMENT ON COLUMN upload_job.status IS '上传任务状态：READY_FOR_CONFIRM 待确认、IMPORTED 已确认登记、FAILED 失败、QUARANTINED 隔离待处置、CANCELLED 已取消；上传与预检同步执行，不落库中间态';
COMMENT ON COLUMN upload_job.original_name IS '规范化后的原始文件名（去除路径和控制字符）';
COMMENT ON COLUMN upload_job.size_bytes IS '实际暂存的文件字节数，未完成暂存时为 0';
COMMENT ON COLUMN upload_job.declared_mime_type IS '客户端声明的 MIME 类型，仅作一致性核对参考，不作为可信结论';
COMMENT ON COLUMN upload_job.detected_mime_type IS '服务端根据文件内容探测到的 MIME 类型';
COMMENT ON COLUMN upload_job.mime_type IS '预检通过后写入文件对象的规范 MIME 类型';
COMMENT ON COLUMN upload_job.sha256 IS '服务端按文件内容计算的 SHA-256 摘要（64 位十六进制），未完成暂存时为空';
COMMENT ON COLUMN upload_job.file_object_id IS '关联的文件对象 ID，未完成暂存或预检失败时为空';
COMMENT ON COLUMN upload_job.duplicate_file_id IS '同空间同摘要重复候选文件对象 ID，无重复时为空';
COMMENT ON COLUMN upload_job.failure_code IS '预检失败原因代码，如 UNSUPPORTED_EXTENSION、FILE_TOO_LARGE、MIME_MISMATCH；成功时为空字符串';
COMMENT ON COLUMN upload_job.failure_reason IS '面向用户的预检失败或隔离原因说明，成功时为空字符串';
COMMENT ON COLUMN upload_job.confirm_action IS '确认动作：CREATE_ASSET 新建资产、APPEND_VERSION 追加版本、LINK_EXISTING 关联已有资产、SKIP 跳过；未确认时为空字符串';
COMMENT ON COLUMN upload_job.result_asset_id IS '确认后关联或创建的资产 ID，未确认为空';
COMMENT ON COLUMN upload_job.result_version_id IS '追加版本动作生成的资产版本 ID，未追加为空';
COMMENT ON COLUMN upload_job.created_by IS '上传人用户 ID';
COMMENT ON COLUMN upload_job.created_at IS '创建时间（带时区）';
COMMENT ON COLUMN upload_job.updated_at IS '最近更新时间（带时区）';
COMMENT ON COLUMN upload_job.lock_version IS '乐观锁版本号，用于并发确认和取消控制';

CREATE INDEX idx_upload_job_workspace_created
    ON upload_job(workspace_id, created_at DESC, id DESC);
COMMENT ON INDEX idx_upload_job_workspace_created IS '上传任务索引：按工作空间倒序查询上传队列';
CREATE INDEX idx_upload_job_workspace_batch
    ON upload_job(workspace_id, batch_id, created_at DESC, id DESC);
COMMENT ON INDEX idx_upload_job_workspace_batch IS '上传任务索引：按批次筛选上传队列';
CREATE INDEX idx_upload_job_workspace_status
    ON upload_job(workspace_id, status, created_at DESC);
COMMENT ON INDEX idx_upload_job_workspace_status IS '上传任务索引：按状态筛选上传队列';
