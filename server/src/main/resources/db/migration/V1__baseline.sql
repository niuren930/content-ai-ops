-- 基线迁移：创建平台核心表结构，包括工作空间、成员、文件对象、内容资产与审计事件。
-- 主键统一使用 UUID，由 pgcrypto 提供的 gen_random_uuid() 生成。
-- 表、字段、索引注释通过 COMMENT ON 写入数据库目录，供表设计器与数据库工具展示。

CREATE EXTENSION IF NOT EXISTS pgcrypto;

CREATE TABLE IF NOT EXISTS workspace (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name VARCHAR(160) NOT NULL,
    timezone VARCHAR(64) NOT NULL DEFAULT 'UTC',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by VARCHAR(160),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by VARCHAR(160),
    lock_version BIGINT NOT NULL DEFAULT 0
);

COMMENT ON TABLE workspace IS '工作空间：平台内数据隔离与协作的基本单位';
COMMENT ON COLUMN workspace.id IS '主键';
COMMENT ON COLUMN workspace.name IS '工作空间名称';
COMMENT ON COLUMN workspace.timezone IS '默认时区（IANA 时区名，如 Asia/Shanghai）';
COMMENT ON COLUMN workspace.created_at IS '创建时间';
COMMENT ON COLUMN workspace.created_by IS '创建人标识（通常为用户 ID 字符串）';
COMMENT ON COLUMN workspace.updated_at IS '最近更新时间';
COMMENT ON COLUMN workspace.updated_by IS '最近更新人标识（通常为用户 ID 字符串）';
COMMENT ON COLUMN workspace.lock_version IS '乐观锁版本号，用于并发更新控制';

CREATE TABLE IF NOT EXISTS membership (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    subject VARCHAR(160) NOT NULL,
    role_code VARCHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (workspace_id, subject)
);

COMMENT ON TABLE membership IS '工作空间成员：记录用户（主体）在工作空间中的角色与状态';
COMMENT ON COLUMN membership.id IS '主键';
COMMENT ON COLUMN membership.workspace_id IS '所属工作空间 ID';
COMMENT ON COLUMN membership.subject IS '成员主体标识，当前写入用户 ID 字符串';
COMMENT ON COLUMN membership.role_code IS '角色代码：OWNER/ADMIN/OPERATOR/PRODUCER/REVIEWER/VIEWER';
COMMENT ON COLUMN membership.status IS '成员状态，ACTIVE 表示有效成员';
COMMENT ON COLUMN membership.created_at IS '创建时间';

CREATE TABLE IF NOT EXISTS file_object (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    original_name VARCHAR(512) NOT NULL,
    size_bytes BIGINT NOT NULL CHECK (size_bytes >= 0),
    mime_type VARCHAR(255),
    sha256 CHAR(64) NOT NULL,
    object_key VARCHAR(1024) NOT NULL,
    upload_status VARCHAR(40) NOT NULL,
    security_status VARCHAR(40) NOT NULL DEFAULT 'NOT_SCANNED',
    content_processing_status VARCHAR(40) NOT NULL DEFAULT 'NOT_STARTED',
    storage_revision INTEGER NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (workspace_id, sha256, storage_revision)
);

COMMENT ON TABLE file_object IS '文件对象：记录上传到对象存储的原始文件及其处理状态';
COMMENT ON COLUMN file_object.id IS '主键';
COMMENT ON COLUMN file_object.workspace_id IS '所属工作空间 ID';
COMMENT ON COLUMN file_object.original_name IS '原始文件名';
COMMENT ON COLUMN file_object.size_bytes IS '文件大小（字节），不能为负';
COMMENT ON COLUMN file_object.mime_type IS 'MIME 类型';
COMMENT ON COLUMN file_object.sha256 IS '文件内容 SHA-256 摘要（64 位十六进制）';
COMMENT ON COLUMN file_object.object_key IS '对象存储键（存储路径）';
COMMENT ON COLUMN file_object.upload_status IS '上传状态';
COMMENT ON COLUMN file_object.security_status IS '安全扫描状态，默认未扫描（NOT_SCANNED）';
COMMENT ON COLUMN file_object.content_processing_status IS '内容处理状态，默认未开始（NOT_STARTED）';
COMMENT ON COLUMN file_object.storage_revision IS '存储修订号，用于区分同一摘要的多次存储';
COMMENT ON COLUMN file_object.created_at IS '创建时间';

CREATE TABLE IF NOT EXISTS asset (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    title VARCHAR(512) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'DRAFT',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by VARCHAR(160),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by VARCHAR(160),
    lock_version BIGINT NOT NULL DEFAULT 0
);

COMMENT ON TABLE asset IS '内容资产：工作空间内受管理的标题级内容对象';
COMMENT ON COLUMN asset.id IS '主键';
COMMENT ON COLUMN asset.workspace_id IS '所属工作空间 ID';
COMMENT ON COLUMN asset.title IS '资产标题';
COMMENT ON COLUMN asset.status IS '生命周期状态：DRAFT/PUBLISHED/WITHDRAWN';
COMMENT ON COLUMN asset.created_at IS '创建时间';
COMMENT ON COLUMN asset.created_by IS '创建人标识（通常为用户 ID 字符串）';
COMMENT ON COLUMN asset.updated_at IS '最近更新时间';
COMMENT ON COLUMN asset.updated_by IS '最近更新人标识（通常为用户 ID 字符串）';
COMMENT ON COLUMN asset.lock_version IS '乐观锁版本号，用于并发更新控制';

CREATE TABLE IF NOT EXISTS audit_event (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    workspace_id UUID REFERENCES workspace(id),
    subject VARCHAR(160),
    action VARCHAR(128) NOT NULL,
    object_type VARCHAR(128),
    object_id UUID,
    outcome VARCHAR(32) NOT NULL,
    request_id VARCHAR(128),
    trace_id VARCHAR(128),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

COMMENT ON TABLE audit_event IS '审计事件：记录登录、工作空间、成员与资产等关键操作，用于安全追溯';
COMMENT ON COLUMN audit_event.id IS '主键';
COMMENT ON COLUMN audit_event.workspace_id IS '所属工作空间 ID；注册、登录等事件可为空';
COMMENT ON COLUMN audit_event.subject IS '操作主体标识，如用户名或用户 ID 字符串';
COMMENT ON COLUMN audit_event.action IS '审计动作代码，如 AUTH_LOGIN、WORKSPACE_CREATE';
COMMENT ON COLUMN audit_event.object_type IS '操作对象类型，如 User、Workspace、Membership、Asset';
COMMENT ON COLUMN audit_event.object_id IS '操作对象 ID';
COMMENT ON COLUMN audit_event.outcome IS '操作结果，如 SUCCESS、DENIED';
COMMENT ON COLUMN audit_event.request_id IS '请求追踪 ID（对应 X-Request-Id 请求头）';
COMMENT ON COLUMN audit_event.trace_id IS '链路追踪 ID（对应 X-Trace-Id 请求头）';
COMMENT ON COLUMN audit_event.created_at IS '事件发生时间';

CREATE INDEX IF NOT EXISTS idx_membership_workspace ON membership(workspace_id);
COMMENT ON INDEX idx_membership_workspace IS '成员索引：按工作空间查询成员列表';
CREATE INDEX IF NOT EXISTS idx_file_object_workspace_sha ON file_object(workspace_id, sha256);
COMMENT ON INDEX idx_file_object_workspace_sha IS '文件对象索引：按工作空间与文件摘要查询';
CREATE INDEX IF NOT EXISTS idx_asset_workspace ON asset(workspace_id);
COMMENT ON INDEX idx_asset_workspace IS '资产索引：按工作空间查询资产列表';
CREATE INDEX IF NOT EXISTS idx_audit_workspace_created ON audit_event(workspace_id, created_at DESC);
COMMENT ON INDEX idx_audit_workspace_created IS '审计索引：按工作空间倒序查询最近的审计事件';

