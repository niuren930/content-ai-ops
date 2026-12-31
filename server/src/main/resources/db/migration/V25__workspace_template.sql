ALTER TABLE workspace ADD COLUMN template_code varchar(48);
COMMENT ON COLUMN workspace.template_code IS '创建时使用的场景模板代码，空值代表通用或历史空间。仅用于引导，实际功能和角色由空间独立管理。';
