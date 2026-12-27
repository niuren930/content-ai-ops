-- 成功回执与业务同事务提交，不缓存响应正文、会话或历史授权，不自动过期以防旧命令再次创建。
CREATE TABLE command_receipt (
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    actor_id UUID NOT NULL REFERENCES user_account(id),
    operation VARCHAR(64) NOT NULL CHECK (operation IN ('ASSET_CREATE','UPLOAD_BATCH_CREATE','IMPORT_PREVIEW_CREATE')),
    request_key UUID NOT NULL,
    fingerprint CHAR(64) NOT NULL CHECK (fingerprint ~ '^[0-9a-f]{64}$'),
    result_id UUID NOT NULL,
    request_id VARCHAR(128),
    trace_id VARCHAR(128),
    created_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY(workspace_id,actor_id,operation,request_key)
);
COMMENT ON TABLE command_receipt IS '成功创建命令的不可变幂等回执，与业务和审计同事务提交；失败不消耗键，不保存正文或历史授权';
COMMENT ON COLUMN command_receipt.workspace_id IS '命令所属工作空间，回执按空间隔离';
COMMENT ON COLUMN command_receipt.actor_id IS '命令发起主体，相同键在不同主体间独立';
COMMENT ON COLUMN command_receipt.operation IS '操作类型：ASSET_CREATE 创建资产、UPLOAD_BATCH_CREATE 创建上传批次、IMPORT_PREVIEW_CREATE 创建导入预览';
COMMENT ON COLUMN command_receipt.request_key IS '调用方为同一命令保留的 UUID 幂等键，在空间、主体和操作内唯一';
COMMENT ON COLUMN command_receipt.fingerprint IS '服务端规范化参数的 SHA-256 十六进制摘要，同键异参拒绝，不保存原参数';
COMMENT ON COLUMN command_receipt.result_id IS '首次成功创建的业务对象标识，重放重新鉴权后读取该对象当前状态';
COMMENT ON COLUMN command_receipt.request_id IS '首次成功请求标识，最长一百二十八字符，非 HTTP 调用可为空';
COMMENT ON COLUMN command_receipt.trace_id IS '首次成功调用链标识，最长一百二十八字符，非 HTTP 调用可为空';
COMMENT ON COLUMN command_receipt.created_at IS '首次成功提交命令的时间，UTC 时区';
ALTER TABLE outbox_event ADD COLUMN request_id VARCHAR(128);
ALTER TABLE outbox_event ADD COLUMN trace_id VARCHAR(128);
COMMENT ON COLUMN outbox_event.request_id IS '发起此事件的请求标识，最长一百二十八字符；历史缺失为空，读取时按事件身份回退';
COMMENT ON COLUMN outbox_event.trace_id IS '发起此事件的调用链标识，中继和重试保留；历史缺失为空，不反推历史 HTTP 请求';
ALTER TABLE file_processing_task ADD COLUMN request_id VARCHAR(128);
ALTER TABLE file_processing_task ADD COLUMN trace_id VARCHAR(128);
COMMENT ON COLUMN file_processing_task.request_id IS '发起当前扫描流程的请求标识，最长一百二十八字符；终态失败后新上传重试切换到新请求';
COMMENT ON COLUMN file_processing_task.trace_id IS '当前扫描流程调用链标识，普通重试和租约回收保持；历史缺失为空并按任务身份回退';
CREATE INDEX idx_outbox_workspace_trace ON outbox_event(workspace_id,trace_id);
CREATE INDEX idx_processing_workspace_trace ON file_processing_task(workspace_id,trace_id);
