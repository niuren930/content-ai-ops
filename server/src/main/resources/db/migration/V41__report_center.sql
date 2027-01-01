-- 沿用已有的请求摘要与空间锁，重发命令不会分叉出第二个版本或分享。
ALTER TABLE command_receipt DROP CONSTRAINT command_receipt_operation_check;
ALTER TABLE command_receipt ADD CONSTRAINT command_receipt_operation_check CHECK (operation IN
    ('ASSET_CREATE','UPLOAD_BATCH_CREATE','IMPORT_PREVIEW_CREATE','REPORT_GENERATE','REPORT_EXPORT','REPORT_SHARE'));
COMMENT ON COLUMN command_receipt.operation IS '操作类型，ASSET_CREATE 创建资产、UPLOAD_BATCH_CREATE 创建上传批次、IMPORT_PREVIEW_CREATE 创建导入预览、REPORT_GENERATE 确认生成报告、REPORT_EXPORT 导出版本、REPORT_SHARE 定向分享';

CREATE TABLE report_snapshot (
    workspace_id UUID NOT NULL,
    id UUID NOT NULL,
    owner_id UUID NOT NULL,
    report_id UUID NOT NULL,
    template TEXT NOT NULL,
    payload JSONB NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    version_no INTEGER CHECK (version_no > 0),
    PRIMARY KEY(workspace_id,id),
    UNIQUE(workspace_id,report_id,version_no),
    UNIQUE(workspace_id,id,owner_id),
    FOREIGN KEY(workspace_id,owner_id) REFERENCES membership(workspace_id,user_id)
);
COMMENT ON TABLE report_snapshot IS '报告预览与确认后的不可变数据快照，只有生成作业成功的版本可交付';
COMMENT ON COLUMN report_snapshot.workspace_id IS '所属工作空间';
COMMENT ON COLUMN report_snapshot.id IS '一次性预览标识，确认后作为版本标识';
COMMENT ON COLUMN report_snapshot.owner_id IS '创建人账号，查看和交付时复查权限';
COMMENT ON COLUMN report_snapshot.report_id IS '同一报告的稳定标识，预览时确定';
COMMENT ON COLUMN report_snapshot.template IS '模板键，core.readiness 准备、core.production 制作、core.usage 使用';
COMMENT ON COLUMN report_snapshot.payload IS '冻结的参数、模板版本、观察时刻、指标与口径、范围证据标识与可选明细，不含原文';
COMMENT ON COLUMN report_snapshot.expires_at IS '预览确认截止时刻，UTC，已确认后不再适用';
COMMENT ON COLUMN report_snapshot.version_no IS '确认时在同一报告内递增的版本序号，空为尚未确认';

CREATE TABLE report_job (
    workspace_id UUID NOT NULL,
    id UUID NOT NULL,
    owner_id UUID NOT NULL,
    version_id UUID NOT NULL,
    kind TEXT NOT NULL CHECK (kind IN ('GENERATE','HTML','MARKDOWN','CSV')),
    status TEXT NOT NULL CHECK (status IN ('QUEUED','RUNNING','FAILED','SUCCEEDED')),
    attempt INTEGER NOT NULL DEFAULT 0 CHECK (attempt >= 0),
    created_at TIMESTAMPTZ NOT NULL,
    lease_until TIMESTAMPTZ,
    finished_at TIMESTAMPTZ,
    content BYTEA,
    PRIMARY KEY(workspace_id,id),
    FOREIGN KEY(workspace_id,version_id,owner_id) REFERENCES report_snapshot(workspace_id,id,owner_id),
    CHECK ((status='RUNNING')=(lease_until IS NOT NULL)),
    CHECK ((status IN ('FAILED','SUCCEEDED'))=(finished_at IS NOT NULL)),
    CHECK ((kind<>'GENERATE' AND status='SUCCEEDED')=(content IS NOT NULL))
);
COMMENT ON TABLE report_job IS '生成与导出共用的可恢复作业，尝试序号隔离过期执行者';
COMMENT ON COLUMN report_job.workspace_id IS '所属工作空间';
COMMENT ON COLUMN report_job.id IS '作业标识，导出时兼作文件领取标识';
COMMENT ON COLUMN report_job.owner_id IS '发起人账号';
COMMENT ON COLUMN report_job.version_id IS '已确认的快照版本';
COMMENT ON COLUMN report_job.kind IS 'GENERATE 生成版本，HTML、MARKDOWN、CSV 按指定格式导出';
COMMENT ON COLUMN report_job.status IS 'QUEUED 排队、RUNNING 执行、FAILED 失败、SUCCEEDED 成功';
COMMENT ON COLUMN report_job.attempt IS '已领取次数，租约回收后递增';
COMMENT ON COLUMN report_job.created_at IS '首次提交时刻，UTC';
COMMENT ON COLUMN report_job.lease_until IS '执行租约截止时刻，UTC，未执行为空';
COMMENT ON COLUMN report_job.finished_at IS '最后成功或失败时刻，UTC，重试排队后置空';
COMMENT ON COLUMN report_job.content IS '成功导出的 UTF-8 文件，生成作业和未完成作业为空';

CREATE TABLE report_share (
    workspace_id UUID NOT NULL,
    id UUID NOT NULL,
    version_id UUID NOT NULL,
    recipient_id UUID NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    feedback TEXT CHECK (feedback IN ('HELPFUL','CHECK_SCOPE','CHECK_DATA','RESOLVED')),
    PRIMARY KEY(workspace_id,id),
    FOREIGN KEY(workspace_id,version_id) REFERENCES report_snapshot(workspace_id,id),
    FOREIGN KEY(workspace_id,recipient_id) REFERENCES membership(workspace_id,user_id)
);
COMMENT ON TABLE report_share IS '定向只读分享，授权只覆盖单个版本；接收人可标记该版本的问题';
COMMENT ON COLUMN report_share.workspace_id IS '所属工作空间';
COMMENT ON COLUMN report_share.id IS '站内分享标识，单凭标识不能访问';
COMMENT ON COLUMN report_share.version_id IS '仅允许查看该版本';
COMMENT ON COLUMN report_share.recipient_id IS '指定的本空间接收账号';
COMMENT ON COLUMN report_share.expires_at IS '分享失效时刻，UTC，截止时刻本身不可访问';
COMMENT ON COLUMN report_share.revoked_at IS '创建者主动撤销时刻，UTC，未撤销为空';
COMMENT ON COLUMN report_share.feedback IS '接收人标记 HELPFUL 有用、CHECK_SCOPE 范围有误、CHECK_DATA 数据待核对，创建者处理后 RESOLVED，未反馈为空';
CREATE INDEX idx_report_expiration ON report_snapshot(expires_at) WHERE version_no IS NULL;
CREATE INDEX idx_report_owner ON report_snapshot(workspace_id,owner_id,report_id,version_no DESC) WHERE version_no IS NOT NULL;
CREATE UNIQUE INDEX idx_report_generation ON report_job(workspace_id,version_id) WHERE kind='GENERATE';
CREATE INDEX idx_report_queue ON report_job(created_at,id) WHERE status IN ('QUEUED','RUNNING');
CREATE INDEX idx_report_shares ON report_share(workspace_id,version_id,expires_at DESC);
CREATE INDEX idx_report_recipient ON report_share(workspace_id,recipient_id,expires_at DESC) WHERE revoked_at IS NULL;
