-- 角色标识由服务端生成，内置代码继续沿用原有约束，角色名在各空间内独立。
CREATE TABLE workspace_custom_role (
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    id UUID NOT NULL,
    name VARCHAR(64) NOT NULL CHECK (btrim(name) <> ''),
    description VARCHAR(240) NOT NULL,
    data_scope VARCHAR(16) NOT NULL CHECK (data_scope IN ('RELATED','WORKSPACE')),
    permissions TEXT NOT NULL CHECK (permissions <> '' AND NOT ('WORKSPACE_MANAGE_MEMBERS' = ANY(string_to_array(permissions, ',')))),
    enabled BOOLEAN NOT NULL,
    lock_version BIGINT NOT NULL CHECK (lock_version >= 0),
    updated_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (workspace_id, id)
);
CREATE UNIQUE INDEX workspace_custom_role_name ON workspace_custom_role(workspace_id, lower(name));
COMMENT ON TABLE workspace_custom_role IS '空间内的自定义业务角色，权限更新时保留成员关联';
COMMENT ON COLUMN workspace_custom_role.workspace_id IS '角色所属工作空间 ID';
COMMENT ON COLUMN workspace_custom_role.id IS '不可变角色标识，角色代码为 R_ 拼接此 UUID';
COMMENT ON COLUMN workspace_custom_role.name IS '空间内唯一的显示名称，不区分大小写';
COMMENT ON COLUMN workspace_custom_role.description IS '角色用途和分工说明，未填写为空字符串';
COMMENT ON COLUMN workspace_custom_role.data_scope IS 'RELATED 本人及受派数据，WORKSPACE 整个空间，仅作用于本角色授予的操作';
COMMENT ON COLUMN workspace_custom_role.permissions IS '以逗号分隔的 WorkspacePermission 操作代码，禁止授予成员管理权';
COMMENT ON COLUMN workspace_custom_role.enabled IS '启用时按权限授权，停用时保留分配但不授予权限';
COMMENT ON COLUMN workspace_custom_role.lock_version IS '角色配置乐观锁版本，从零递增';
COMMENT ON COLUMN workspace_custom_role.updated_at IS '最近配置时间，带时区绝对时间，按 UTC 存储';

ALTER TABLE membership DROP CONSTRAINT membership_role_code_check;
ALTER TABLE membership_role DROP CONSTRAINT membership_role_code_check;
ALTER TABLE membership ADD CONSTRAINT membership_role_code_check CHECK (
    role_code IN ('OWNER','ADMIN','OPERATOR','PRODUCER','REVIEWER','PUBLISHER','CONSUMER','VIEWER')
    OR role_code ~ '^R_[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
);
COMMENT ON COLUMN membership.role_code IS '兼容展示的主角色，内置代码或 R_ 加自定义角色 UUID';
ALTER TABLE membership_role ADD CONSTRAINT membership_role_code_check CHECK (
    role_code IN ('OWNER','ADMIN','OPERATOR','PRODUCER','REVIEWER','PUBLISHER','CONSUMER','VIEWER')
    OR role_code ~ '^R_[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
);
COMMENT ON COLUMN membership_role.role_code IS '授权角色，内置代码或 R_ 加自定义角色 UUID';
ALTER TABLE membership_role ADD COLUMN custom_role_id UUID GENERATED ALWAYS AS
    (CASE WHEN left(role_code, 2) = 'R_' THEN substr(role_code, 3)::uuid END) STORED;
COMMENT ON COLUMN membership_role.custom_role_id IS '从自定义角色代码提取的 ID，与空间联合约束，内置角色为空';
ALTER TABLE membership_role ADD CONSTRAINT membership_custom_role_fk
    FOREIGN KEY(workspace_id, custom_role_id) REFERENCES workspace_custom_role(workspace_id, id);
CREATE INDEX membership_custom_role_idx ON membership_role(workspace_id, custom_role_id) WHERE custom_role_id IS NOT NULL;
COMMENT ON COLUMN workspace_invitation.role_codes IS '拟授予的角色代码，以逗号分隔，允许自定义角色代码，禁止 OWNER';
