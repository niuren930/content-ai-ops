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

CREATE TABLE IF NOT EXISTS membership (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    subject VARCHAR(160) NOT NULL,
    role_code VARCHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (workspace_id, subject)
);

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

CREATE INDEX IF NOT EXISTS idx_membership_workspace ON membership(workspace_id);
CREATE INDEX IF NOT EXISTS idx_file_object_workspace_sha ON file_object(workspace_id, sha256);
CREATE INDEX IF NOT EXISTS idx_asset_workspace ON asset(workspace_id);
CREATE INDEX IF NOT EXISTS idx_audit_workspace_created ON audit_event(workspace_id, created_at DESC);

