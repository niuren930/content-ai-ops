-- 管理身份不隐含内容权限；原角色原样迁入角色集合，不自动补发业务角色。
ALTER TABLE membership ADD COLUMN lock_version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE membership ADD CONSTRAINT membership_lock_version_check CHECK (lock_version >= 0);
ALTER TABLE membership ADD CONSTRAINT membership_workspace_user_key UNIQUE (workspace_id, user_id);

CREATE TABLE membership_role (
    workspace_id UUID NOT NULL,
    user_id UUID NOT NULL,
    role_code VARCHAR(64) NOT NULL,
    PRIMARY KEY (workspace_id, user_id, role_code),
    CONSTRAINT membership_role_member_fk FOREIGN KEY (workspace_id, user_id)
        REFERENCES membership(workspace_id, user_id),
    CONSTRAINT membership_role_code_check CHECK (
        role_code IN ('OWNER', 'ADMIN', 'OPERATOR', 'PRODUCER', 'REVIEWER', 'PUBLISHER', 'CONSUMER', 'VIEWER')
    )
);

INSERT INTO membership_role (workspace_id, user_id, role_code)
SELECT workspace_id, user_id, role_code FROM membership WHERE user_id IS NOT NULL;

ALTER TABLE membership DROP CONSTRAINT membership_role_code_check;
ALTER TABLE membership ADD CONSTRAINT membership_role_code_check CHECK (
    role_code IN ('OWNER', 'ADMIN', 'OPERATOR', 'PRODUCER', 'REVIEWER', 'PUBLISHER', 'CONSUMER', 'VIEWER')
);

COMMENT ON TABLE membership_role IS '成员明确分配的角色组合，管理角色不自动获得正文权限';
COMMENT ON COLUMN membership_role.workspace_id IS '所属工作空间 ID，与用户 ID 共同关联同空间成员';
COMMENT ON COLUMN membership_role.user_id IS '被分配角色的用户账户 ID';
COMMENT ON COLUMN membership_role.role_code IS '明确分配的角色代码：OWNER/ADMIN/OPERATOR/PRODUCER/REVIEWER/PUBLISHER/CONSUMER/VIEWER';
COMMENT ON COLUMN membership.lock_version IS '成员角色与状态配置的并发版本';
COMMENT ON COLUMN membership.role_code IS '兼容主角色，仅用于展示；权限以 membership_role 的完整集合为准';
