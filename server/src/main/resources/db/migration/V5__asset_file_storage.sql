-- D2 文件存储基线迁移：建立资产与文件对象的租户内关联，并补充文件完整性约束。

ALTER TABLE asset
    ADD CONSTRAINT asset_workspace_id_id_key UNIQUE (workspace_id, id);
COMMENT ON CONSTRAINT asset_workspace_id_id_key ON asset IS '租户复合唯一键：供资产文件关联执行同工作空间外键校验';

ALTER TABLE file_object
    ADD CONSTRAINT file_object_workspace_id_id_key UNIQUE (workspace_id, id);
COMMENT ON CONSTRAINT file_object_workspace_id_id_key ON file_object IS '租户复合唯一键：供资产文件关联执行同工作空间外键校验';

CREATE TABLE IF NOT EXISTS asset_file (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    asset_id UUID NOT NULL,
    file_object_id UUID NOT NULL,
    created_by VARCHAR(160) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT asset_file_asset_fk
        FOREIGN KEY (workspace_id, asset_id) REFERENCES asset(workspace_id, id),
    CONSTRAINT asset_file_file_object_fk
        FOREIGN KEY (workspace_id, file_object_id) REFERENCES file_object(workspace_id, id),
    CONSTRAINT asset_file_unique
        UNIQUE (workspace_id, asset_id, file_object_id)
);

COMMENT ON TABLE asset_file IS '资产文件关联：同一工作空间内内容资产与文件对象的多对多关系';
COMMENT ON COLUMN asset_file.id IS '关联主键';
COMMENT ON COLUMN asset_file.workspace_id IS '所属工作空间 ID';
COMMENT ON COLUMN asset_file.asset_id IS '关联的内容资产 ID';
COMMENT ON COLUMN asset_file.file_object_id IS '关联的文件对象 ID';
COMMENT ON COLUMN asset_file.created_by IS '建立关联的用户 ID';
COMMENT ON COLUMN asset_file.created_at IS '建立关联的时间';

CREATE INDEX IF NOT EXISTS idx_asset_file_asset
    ON asset_file(workspace_id, asset_id, created_at DESC, id DESC);
COMMENT ON INDEX idx_asset_file_asset IS '资产文件索引：按工作空间与资产倒序查询关联文件';

ALTER TABLE file_object
    ADD CONSTRAINT file_object_size_positive_check CHECK (size_bytes > 0) NOT VALID;
COMMENT ON CONSTRAINT file_object_size_positive_check ON file_object IS '文件大小约束：上传文件必须大于 0 字节';

ALTER TABLE file_object
    ADD CONSTRAINT file_object_sha256_format_check CHECK (sha256 ~ '^[0-9a-f]{64}$') NOT VALID;
COMMENT ON CONSTRAINT file_object_sha256_format_check ON file_object IS '文件摘要约束：SHA-256 必须为 64 位小写十六进制';

ALTER TABLE file_object
    ADD CONSTRAINT file_object_upload_status_check CHECK (upload_status IN ('UPLOADED')) NOT VALID;
COMMENT ON CONSTRAINT file_object_upload_status_check ON file_object IS '上传状态约束：当前文件对象仅允许 UPLOADED';

ALTER TABLE file_object
    ADD CONSTRAINT file_object_security_status_check
    CHECK (security_status IN ('NOT_SCANNED', 'CLEAN', 'INFECTED')) NOT VALID;
COMMENT ON CONSTRAINT file_object_security_status_check ON file_object IS '安全状态约束：NOT_SCANNED/CLEAN/INFECTED';

ALTER TABLE file_object
    ADD CONSTRAINT file_object_content_processing_status_check
    CHECK (content_processing_status IN ('NOT_STARTED', 'PROCESSING', 'COMPLETED', 'FAILED')) NOT VALID;
COMMENT ON CONSTRAINT file_object_content_processing_status_check ON file_object IS '内容处理状态约束：NOT_STARTED/PROCESSING/COMPLETED/FAILED';
