-- 复用原有成功回执，不改变既有操作及历史数据。
ALTER TABLE command_receipt DROP CONSTRAINT command_receipt_operation_check;
ALTER TABLE command_receipt ADD CONSTRAINT command_receipt_operation_check CHECK(operation IN
    ('ASSET_CREATE','UPLOAD_BATCH_CREATE','IMPORT_PREVIEW_CREATE','REPORT_GENERATE','REPORT_EXPORT','REPORT_SHARE','INDUSTRY_CHANGE'));
COMMENT ON COLUMN command_receipt.operation IS '操作类型，ASSET_CREATE 创建资产、UPLOAD_BATCH_CREATE 创建上传批次、IMPORT_PREVIEW_CREATE 创建导入预览、REPORT_GENERATE 确认生成报告、REPORT_EXPORT 导出版本、REPORT_SHARE 定向分享、INDUSTRY_CHANGE 行业能力变更';

CREATE TABLE industry_binding (
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    module TEXT NOT NULL,
    epoch BIGINT NOT NULL CHECK(epoch>0),
    version TEXT NOT NULL,
    digest TEXT NOT NULL CHECK(digest ~ '^[0-9a-f]{64}$'),
    rule TEXT NOT NULL,
    behavior INTEGER NOT NULL CHECK(behavior>0),
    enabled BOOLEAN NOT NULL,
    types JSONB NOT NULL,
    actor_id UUID NOT NULL,
    changed_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY(workspace_id,module,epoch),
    FOREIGN KEY(workspace_id,actor_id) REFERENCES membership(workspace_id,user_id)
);
COMMENT ON TABLE industry_binding IS '行业覆盖规则变更历史，只追加，空间和模块内最大代次为当前状态';
COMMENT ON COLUMN industry_binding.workspace_id IS '所属工作空间，所有关联均按空间隔离';
COMMENT ON COLUMN industry_binding.module IS '装配的行业模块键';
COMMENT ON COLUMN industry_binding.epoch IS '绑定代次及配置修订，首次为一，每次成功变更加一';
COMMENT ON COLUMN industry_binding.version IS '启用时模块的精确代码版本';
COMMENT ON COLUMN industry_binding.digest IS '受信模块包的 SHA-256 十六进制摘要';
COMMENT ON COLUMN industry_binding.rule IS '行业覆盖规则的命名空间键';
COMMENT ON COLUMN industry_binding.behavior IS '绑定的规则行为版本，从一开始';
COMMENT ON COLUMN industry_binding.enabled IS '本次变更后是否启用，停用时拒绝已绑定需求继续执行';
COMMENT ON COLUMN industry_binding.types IS '本模块管理的需求类型编码字符串数组，模块缺席时仍保留归属';
COMMENT ON COLUMN industry_binding.actor_id IS '执行变更的管理员账号';
COMMENT ON COLUMN industry_binding.changed_at IS '管理员确认变更的 UTC 时刻';

CREATE TABLE industry_preview (
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    id UUID NOT NULL,
    actor_id UUID NOT NULL,
    module TEXT NOT NULL,
    action TEXT NOT NULL CHECK(action IN ('ENABLE','CONFIGURE','DISABLE')),
    behavior INTEGER NOT NULL CHECK(behavior>0),
    expected_epoch BIGINT NOT NULL CHECK(expected_epoch>=0),
    fingerprint TEXT NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    confirmed_epoch BIGINT,
    PRIMARY KEY(workspace_id,id),
    FOREIGN KEY(workspace_id,actor_id) REFERENCES membership(workspace_id,user_id),
    FOREIGN KEY(workspace_id,module,confirmed_epoch) REFERENCES industry_binding(workspace_id,module,epoch)
);
COMMENT ON TABLE industry_preview IS '管理员变更行业覆盖规则前的限时预检，成功确认后保留原回执';
COMMENT ON COLUMN industry_preview.workspace_id IS '所属工作空间，所有关联均按空间隔离';
COMMENT ON COLUMN industry_preview.id IS '一次性预检标识';
COMMENT ON COLUMN industry_preview.actor_id IS '生成预检的成员账号，限本人确认';
COMMENT ON COLUMN industry_preview.module IS '本次操作的行业模块键';
COMMENT ON COLUMN industry_preview.action IS 'ENABLE 启用、CONFIGURE 切换默认版本、DISABLE 停用';
COMMENT ON COLUMN industry_preview.behavior IS '预检的目标行为版本';
COMMENT ON COLUMN industry_preview.expected_epoch IS '原绑定代次，尚未启用时为零';
COMMENT ON COLUMN industry_preview.fingerprint IS '预检范围、成员和空间修订、模块及业务水位的摘要';
COMMENT ON COLUMN industry_preview.expires_at IS '预检失效的 UTC 时刻，不含截止时刻';
COMMENT ON COLUMN industry_preview.confirmed_epoch IS '已确认时指向新绑定代次，未确认时为空';

CREATE TABLE requirement_binding (
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    revision_id UUID NOT NULL,
    module TEXT NOT NULL,
    epoch BIGINT NOT NULL,
    PRIMARY KEY(workspace_id,revision_id),
    FOREIGN KEY(workspace_id,revision_id) REFERENCES planning_requirement_revision(workspace_id,id),
    FOREIGN KEY(workspace_id,module,epoch) REFERENCES industry_binding(workspace_id,module,epoch)
);
COMMENT ON TABLE requirement_binding IS '按需求修订固定的单个覆盖规则，已有需求不自动升级';
COMMENT ON COLUMN requirement_binding.workspace_id IS '所属工作空间，所有关联均按空间隔离';
COMMENT ON COLUMN requirement_binding.revision_id IS '不可变需求修订标识';
COMMENT ON COLUMN requirement_binding.module IS '稳定行业模块键';
COMMENT ON COLUMN requirement_binding.epoch IS '创建该修订时所选规则的绑定代次';

CREATE TABLE release_binding (
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    revision_id UUID NOT NULL,
    module TEXT NOT NULL,
    epoch BIGINT NOT NULL,
    PRIMARY KEY(workspace_id,revision_id,module,epoch),
    FOREIGN KEY(workspace_id,revision_id) REFERENCES release_revision(workspace_id,id),
    FOREIGN KEY(workspace_id,module,epoch) REFERENCES industry_binding(workspace_id,module,epoch)
);
COMMENT ON TABLE release_binding IS '清单开放时固化的全部行业检查依赖，后续计划修订不能取消原依赖';
COMMENT ON COLUMN release_binding.workspace_id IS '所属工作空间，所有关联均按空间隔离';
COMMENT ON COLUMN release_binding.revision_id IS '清单开放时的修订标识';
COMMENT ON COLUMN release_binding.module IS '对应的行业模块键';
COMMENT ON COLUMN release_binding.epoch IS '开放时参与计算的需求绑定代次';
CREATE INDEX industry_preview_pending ON industry_preview(workspace_id,expires_at) WHERE confirmed_epoch IS NULL;
CREATE INDEX requirement_binding_scope ON requirement_binding(workspace_id,module,epoch);
CREATE INDEX release_binding_scope ON release_binding(workspace_id,module,epoch);
-- 切换后原批次按既有资格水位过时，旧截止台账不回填。
CREATE TRIGGER industry_binding_qualification_change BEFORE INSERT ON industry_binding
    FOR EACH ROW EXECUTE FUNCTION record_qualification_change();
