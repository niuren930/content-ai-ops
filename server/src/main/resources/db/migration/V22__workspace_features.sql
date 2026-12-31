-- 存量空间完整保留原有业务入口，模块变更复用空间的并发版本。
ALTER TABLE workspace
    ADD COLUMN workspace_mode varchar(16) NOT NULL DEFAULT 'ENTERPRISE'
        CHECK (workspace_mode IN ('SIMPLE', 'TEAM', 'ENTERPRISE')),
    ADD COLUMN enabled_features varchar(160) NOT NULL DEFAULT 'PLANNING,WORK_ORDERS,DISTRIBUTION,FEEDBACK,EXPORT';

COMMENT ON COLUMN workspace.workspace_mode IS '空间预设：SIMPLE 简洁、TEAM 团队协作、ENTERPRISE 企业治理；管理员可在预设基础上调整功能';
COMMENT ON COLUMN workspace.enabled_features IS '实际开启的可选功能，英文逗号分隔：PLANNING 计划、WORK_ORDERS 制作、DISTRIBUTION 分发、FEEDBACK 反馈、EXPORT 导出；空串表示仅基础功能';
