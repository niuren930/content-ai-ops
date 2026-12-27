-- 文件业务归档独立于上传与扫描；历史文件默认为可用，不变更任何既有引用。
ALTER TABLE file_object ADD COLUMN lifecycle_status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE'
    CHECK (lifecycle_status IN ('ACTIVE','ARCHIVED','DELETED'));
ALTER TABLE file_object ADD COLUMN archived_at TIMESTAMPTZ;
ALTER TABLE file_object ADD COLUMN deleted_at TIMESTAMPTZ;
ALTER TABLE file_object ADD COLUMN lifecycle_reason VARCHAR(1000) NOT NULL DEFAULT '';
COMMENT ON TABLE file_object IS '空间级文件对象及摘要墓碑，上传、安全、内容处理和业务生命周期分别管理';
COMMENT ON COLUMN file_object.lifecycle_status IS '业务生命周期：ACTIVE 可用、ARCHIVED 归档且保留字节、DELETED 字节已物理清理且仅保留元数据';
COMMENT ON COLUMN file_object.archived_at IS '最近一次业务归档时间，UTC 时区；未归档为空，恢复后保留以防缩短保留期';
COMMENT ON COLUMN file_object.deleted_at IS '物理字节清理完成时间，UTC 时区；尚未清理为空';
COMMENT ON COLUMN file_object.lifecycle_reason IS '最近一次归档、恢复或物理清理的业务原因，最多一千个字符，不存储对象路径';
CREATE INDEX idx_file_lifecycle ON file_object(workspace_id,lifecycle_status,created_at DESC,id);
COMMENT ON INDEX idx_file_lifecycle IS '按空间和生命周期分页查询文件，创建时间按 UTC 倒序';

CREATE TABLE workspace_file_retention (
    workspace_id UUID PRIMARY KEY REFERENCES workspace(id),
    minimum_retention_days INTEGER NOT NULL CHECK (minimum_retention_days BETWEEN 1 AND 36500),
    physical_deletion_enabled BOOLEAN NOT NULL DEFAULT false,
    lock_version BIGINT NOT NULL CHECK (lock_version >= 0),
    updated_by UUID NOT NULL REFERENCES user_account(id),
    updated_at TIMESTAMPTZ NOT NULL
);
COMMENT ON TABLE workspace_file_retention IS '空间文件保留策略，默认保留三十天且关闭物理删除，任何引用保护均不能关闭';
COMMENT ON COLUMN workspace_file_retention.workspace_id IS '所属工作空间标识，每空间独立配置';
COMMENT ON COLUMN workspace_file_retention.minimum_retention_days IS '最少保留天数，单位为二十四小时，范围为一至三万六千五百天，从创建及最近归档中较晚时刻起算';
COMMENT ON COLUMN workspace_file_retention.physical_deletion_enabled IS '是否允许无引用遗留文件的管理员二次确认清理，默认 false；不触发自动删除';
COMMENT ON COLUMN workspace_file_retention.lock_version IS '策略并发版本，非负整数，每次保存递增';
COMMENT ON COLUMN workspace_file_retention.updated_by IS '最近保存策略的管理员账户标识';
COMMENT ON COLUMN workspace_file_retention.updated_at IS '最近保存策略的时间，UTC 时区';
