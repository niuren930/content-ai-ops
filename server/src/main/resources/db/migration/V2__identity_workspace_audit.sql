-- 身份与审计扩展迁移：新增用户账户表，并为成员、审计事件补充用户关联字段与索引。

CREATE TABLE IF NOT EXISTS user_account (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    username VARCHAR(160) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    display_name VARCHAR(160) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

COMMENT ON TABLE user_account IS '用户账户：平台登录账号信息';
COMMENT ON COLUMN user_account.id IS '主键';
COMMENT ON COLUMN user_account.username IS '登录名，全局唯一';
COMMENT ON COLUMN user_account.password_hash IS '密码摘要，不保存明文密码';
COMMENT ON COLUMN user_account.display_name IS '展示名称';
COMMENT ON COLUMN user_account.status IS '账户状态，ACTIVE 表示可登录，默认 ACTIVE';
COMMENT ON COLUMN user_account.created_at IS '创建时间';
COMMENT ON COLUMN user_account.updated_at IS '最近更新时间';

ALTER TABLE membership ADD COLUMN IF NOT EXISTS user_id UUID REFERENCES user_account(id);
COMMENT ON COLUMN membership.user_id IS '成员关联的用户账户 ID，历史存量数据可为空';
ALTER TABLE audit_event ADD COLUMN IF NOT EXISTS actor_user_id UUID REFERENCES user_account(id);
COMMENT ON COLUMN audit_event.actor_user_id IS '实际操作人用户账户 ID，系统事件或历史存量数据可为空';

CREATE INDEX IF NOT EXISTS idx_user_account_username ON user_account(username);
COMMENT ON INDEX idx_user_account_username IS '用户账户索引：按登录名查询用户';
CREATE INDEX IF NOT EXISTS idx_membership_user_workspace ON membership(user_id, workspace_id);
COMMENT ON INDEX idx_membership_user_workspace IS '成员索引：按用户与工作空间查询成员关系';
CREATE INDEX IF NOT EXISTS idx_audit_actor_created ON audit_event(actor_user_id, created_at DESC);
COMMENT ON INDEX idx_audit_actor_created IS '审计索引：按操作人倒序查询审计事件';

