-- 领域代码约束迁移：先清洗历史域代码，再补充 CHECK 约束。
-- 约束以 NOT VALID 添加，只校验新写入或更新的数据，存量历史行不回扫校验。

-- 成员角色代码清洗：去除首尾空白并统一转为大写，与 WorkspaceRole 取值对齐。
UPDATE membership
SET role_code = upper(trim(role_code))
WHERE role_code IS NOT NULL;

-- 资产状态清洗：去除首尾空白并统一转为大写，与 AssetStatus 取值对齐。
UPDATE asset
SET status = upper(trim(status))
WHERE status IS NOT NULL;

ALTER TABLE membership
    ADD CONSTRAINT membership_role_code_check
    CHECK (role_code IN ('OWNER', 'ADMIN', 'OPERATOR', 'PRODUCER', 'REVIEWER', 'VIEWER')) NOT VALID;
COMMENT ON CONSTRAINT membership_role_code_check ON membership IS '成员角色约束：角色代码只能是 OWNER/ADMIN/OPERATOR/PRODUCER/REVIEWER/VIEWER';

ALTER TABLE asset
    ADD CONSTRAINT asset_status_check
    CHECK (status IN ('DRAFT', 'PUBLISHED', 'WITHDRAWN')) NOT VALID;
COMMENT ON CONSTRAINT asset_status_check ON asset IS '资产状态约束：状态只能是 DRAFT/PUBLISHED/WITHDRAWN';
