-- 校验已存在的领域约束，避免迁移后长期停留在 NOT VALID 状态。
-- 如果历史数据仍包含非法角色或资产状态，迁移会明确失败，而不是把脏数据带入后续版本。

ALTER TABLE membership VALIDATE CONSTRAINT membership_role_code_check;
ALTER TABLE asset VALIDATE CONSTRAINT asset_status_check;
