CREATE TABLE IF NOT EXISTS user_account (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    username VARCHAR(160) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    display_name VARCHAR(160) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

ALTER TABLE membership ADD COLUMN IF NOT EXISTS user_id UUID REFERENCES user_account(id);
ALTER TABLE audit_event ADD COLUMN IF NOT EXISTS actor_user_id UUID REFERENCES user_account(id);

CREATE INDEX IF NOT EXISTS idx_user_account_username ON user_account(username);
CREATE INDEX IF NOT EXISTS idx_membership_user_workspace ON membership(user_id, workspace_id);
CREATE INDEX IF NOT EXISTS idx_audit_actor_created ON audit_event(actor_user_id, created_at DESC);

