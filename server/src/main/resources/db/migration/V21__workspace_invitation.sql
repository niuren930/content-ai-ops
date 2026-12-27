CREATE TABLE workspace_invitation (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    recipient_id UUID NOT NULL REFERENCES user_account(id),
    issuer_id UUID NOT NULL REFERENCES user_account(id),
    role_codes TEXT NOT NULL CHECK (role_codes <> '' AND NOT ('OWNER' = ANY(string_to_array(role_codes, ',')))),
    audience_groups TEXT NOT NULL,
    issued_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL CHECK (expires_at > issued_at),
    UNIQUE (workspace_id, recipient_id)
);
CREATE INDEX idx_invitation_recipient ON workspace_invitation(recipient_id, expires_at);
COMMENT ON TABLE workspace_invitation IS '站内工作空间邀请，每空间每账号至多一份，过期可重发，接受或撤销后删除，历史操作保留在审计中';
COMMENT ON COLUMN workspace_invitation.id IS '本次签发标识，重新签发更换标识，旧标识失效';
COMMENT ON COLUMN workspace_invitation.workspace_id IS '邀请加入的工作空间标识';
COMMENT ON COLUMN workspace_invitation.recipient_id IS '唯一可接受邀请的已注册账号标识';
COMMENT ON COLUMN workspace_invitation.issuer_id IS '本次签发的管理员账号标识，接受时复核管理权限';
COMMENT ON COLUMN workspace_invitation.role_codes IS '拟授予的角色代码，逗号分隔，可含 ADMIN、OPERATOR、PRODUCER、REVIEWER、PUBLISHER、CONSUMER、VIEWER，不可授予 OWNER';
COMMENT ON COLUMN workspace_invitation.audience_groups IS '拟授予的受众组，逗号分隔，空串表示未分配';
COMMENT ON COLUMN workspace_invitation.issued_at IS '本次签发时间，UTC 时区';
COMMENT ON COLUMN workspace_invitation.expires_at IS '失效时间，UTC 时区，签发后七天，到达此刻即不可接受';
