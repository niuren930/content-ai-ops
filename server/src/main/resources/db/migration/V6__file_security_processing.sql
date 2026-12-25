-- D3 文件安全与异步处理基线：补充文件状态更新元数据，并建立 Outbox 与处理任务表。

ALTER TABLE file_object DROP CONSTRAINT file_object_security_status_check;
ALTER TABLE file_object
    ADD CONSTRAINT file_object_security_status_check
    CHECK (security_status IN ('NOT_SCANNED', 'SCANNING', 'CLEAN', 'INFECTED', 'SCAN_FAILED')) NOT VALID;
COMMENT ON CONSTRAINT file_object_security_status_check ON file_object IS '安全状态约束：NOT_SCANNED/SCANNING/CLEAN/INFECTED/SCAN_FAILED';

ALTER TABLE file_object ADD COLUMN updated_at TIMESTAMPTZ;
UPDATE file_object SET updated_at = created_at WHERE updated_at IS NULL;
ALTER TABLE file_object ALTER COLUMN updated_at SET DEFAULT now();
ALTER TABLE file_object ALTER COLUMN updated_at SET NOT NULL;
COMMENT ON COLUMN file_object.updated_at IS '最近更新时间';

ALTER TABLE file_object ADD COLUMN lock_version BIGINT NOT NULL DEFAULT 0;
COMMENT ON COLUMN file_object.lock_version IS '乐观锁版本号，用于安全状态更新控制';

CREATE TABLE outbox_event (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    aggregate_type VARCHAR(64) NOT NULL,
    aggregate_id UUID NOT NULL,
    event_type VARCHAR(128) NOT NULL,
    payload JSONB NOT NULL DEFAULT '{}'::jsonb,
    status VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    attempts INTEGER NOT NULL DEFAULT 0,
    available_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    locked_at TIMESTAMPTZ,
    locked_by VARCHAR(160),
    last_error VARCHAR(1000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    published_at TIMESTAMPTZ,
    CONSTRAINT outbox_event_status_check
        CHECK (status IN ('PENDING', 'PROCESSING', 'PUBLISHED', 'FAILED')),
    CONSTRAINT outbox_event_attempts_check CHECK (attempts >= 0)
);

COMMENT ON TABLE outbox_event IS '事务性 Outbox：业务事务内写入事件，异步中继为处理任务';
COMMENT ON COLUMN outbox_event.workspace_id IS '所属工作空间 ID';
COMMENT ON COLUMN outbox_event.aggregate_type IS '聚合类型，如 FileObject';
COMMENT ON COLUMN outbox_event.aggregate_id IS '聚合主键';
COMMENT ON COLUMN outbox_event.event_type IS '领域事件类型，如 FILE_UPLOADED';
COMMENT ON COLUMN outbox_event.payload IS '事件载荷 JSON';
COMMENT ON COLUMN outbox_event.status IS '中继状态：PENDING/PROCESSING/PUBLISHED/FAILED';
COMMENT ON COLUMN outbox_event.attempts IS '中继尝试次数';
COMMENT ON COLUMN outbox_event.available_at IS '下次可被领取的时间';
COMMENT ON COLUMN outbox_event.locked_at IS '最近领取时间，用于回收僵死任务';
COMMENT ON COLUMN outbox_event.locked_by IS '领取事件的 Worker 标识';
COMMENT ON COLUMN outbox_event.last_error IS '最近一次处理失败原因';
COMMENT ON COLUMN outbox_event.created_at IS '事件创建时间';
COMMENT ON COLUMN outbox_event.published_at IS '成功中继时间';

CREATE INDEX idx_outbox_event_pending
    ON outbox_event(status, available_at, created_at);
COMMENT ON INDEX idx_outbox_event_pending IS 'Outbox 待中继事件索引';

CREATE TABLE file_processing_task (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    file_object_id UUID NOT NULL,
    task_type VARCHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    attempts INTEGER NOT NULL DEFAULT 0,
    max_attempts INTEGER NOT NULL DEFAULT 3,
    available_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    started_at TIMESTAMPTZ,
    finished_at TIMESTAMPTZ,
    last_error VARCHAR(1000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT file_processing_task_file_fk
        FOREIGN KEY (workspace_id, file_object_id) REFERENCES file_object(workspace_id, id),
    CONSTRAINT file_processing_task_unique
        UNIQUE (workspace_id, file_object_id, task_type),
    CONSTRAINT file_processing_task_status_check
        CHECK (status IN ('PENDING', 'PROCESSING', 'COMPLETED', 'FAILED')),
    CONSTRAINT file_processing_task_type_check CHECK (task_type IN ('SECURITY_SCAN')),
    CONSTRAINT file_processing_task_attempts_check
        CHECK (attempts >= 0 AND max_attempts > 0 AND attempts <= max_attempts)
);

COMMENT ON TABLE file_processing_task IS '文件异步处理任务：当前包含恶意内容扫描任务';
COMMENT ON COLUMN file_processing_task.workspace_id IS '所属工作空间 ID';
COMMENT ON COLUMN file_processing_task.file_object_id IS '待处理文件对象 ID';
COMMENT ON COLUMN file_processing_task.task_type IS '任务类型，当前为 SECURITY_SCAN';
COMMENT ON COLUMN file_processing_task.status IS '任务状态：PENDING/PROCESSING/COMPLETED/FAILED';
COMMENT ON COLUMN file_processing_task.attempts IS '已尝试次数';
COMMENT ON COLUMN file_processing_task.max_attempts IS '最大尝试次数';
COMMENT ON COLUMN file_processing_task.available_at IS '下次可被领取的时间';
COMMENT ON COLUMN file_processing_task.started_at IS '最近开始处理时间';
COMMENT ON COLUMN file_processing_task.finished_at IS '最终完成时间';
COMMENT ON COLUMN file_processing_task.last_error IS '最近一次失败原因';
COMMENT ON COLUMN file_processing_task.created_at IS '任务创建时间';
COMMENT ON COLUMN file_processing_task.updated_at IS '最近更新时间';

CREATE INDEX idx_file_processing_task_pending
    ON file_processing_task(status, available_at, created_at);
COMMENT ON INDEX idx_file_processing_task_pending IS '处理任务待领取索引';
