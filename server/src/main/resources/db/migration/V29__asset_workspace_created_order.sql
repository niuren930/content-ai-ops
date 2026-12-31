-- 内容库默认先看最新资产，同一创建时间按资产标识稳定排序；反向扫描兼容最早优先。
CREATE INDEX idx_asset_workspace_created_id ON asset (workspace_id, created_at DESC, id DESC);
COMMENT ON INDEX idx_asset_workspace_created_id IS '内容库按工作空间和创建时间分页，时间相同按资产标识确定先后顺序';
