-- 成员权限显式拒绝优先于所有角色组合授权。
CREATE TABLE membership_permission_deny (
    workspace_id UUID NOT NULL,
    user_id UUID NOT NULL,
    permission VARCHAR(64) NOT NULL CHECK (length(trim(permission)) > 0),
    PRIMARY KEY(workspace_id, user_id, permission),
    FOREIGN KEY(workspace_id, user_id) REFERENCES membership(workspace_id, user_id)
);
COMMENT ON TABLE membership_permission_deny IS '空间成员明确拒绝的操作权限，优先于角色组合中的允许项';
COMMENT ON COLUMN membership_permission_deny.workspace_id IS '权限拒绝所属工作空间标识';
COMMENT ON COLUMN membership_permission_deny.user_id IS '被限制操作的成员用户标识';
COMMENT ON COLUMN membership_permission_deny.permission IS '被拒绝的 WorkspacePermission 枚举代码；删除此项仅恢复角色原有授权';
