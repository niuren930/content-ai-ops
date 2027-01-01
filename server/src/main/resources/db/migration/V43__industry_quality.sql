-- 不为旧版本反推行业结论，兼容未装配任何扩展的空间。
CREATE TABLE industry_version (
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    version_id UUID NOT NULL,
    asset_id UUID NOT NULL,
    type_code TEXT NOT NULL,
    module TEXT NOT NULL,
    epoch BIGINT NOT NULL,
    quality_rule TEXT NOT NULL,
    PRIMARY KEY(workspace_id,version_id),
    FOREIGN KEY(workspace_id,asset_id,version_id) REFERENCES asset_version(workspace_id,asset_id,id),
    FOREIGN KEY(workspace_id,module,epoch) REFERENCES industry_binding(workspace_id,module,epoch)
);
COMMENT ON TABLE industry_version IS '正式资料和草稿的不可变行业绑定，送审、审核和入库复用原配置';
COMMENT ON COLUMN industry_version.workspace_id IS '所属工作空间，不允许跨空间引用';
COMMENT ON COLUMN industry_version.version_id IS '被检查的资产版本标识';
COMMENT ON COLUMN industry_version.asset_id IS '稳定的资产标识，防止后续修订绕过行业类型';
COMMENT ON COLUMN industry_version.type_code IS '注册的行业资料类型编码';
COMMENT ON COLUMN industry_version.module IS '提供行业字段和质量检查的模块键';
COMMENT ON COLUMN industry_version.epoch IS '该版本首次登记时确认的行业配置代次';
COMMENT ON COLUMN industry_version.quality_rule IS '必需专业检查的稳定键';

CREATE TABLE industry_import (
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    job_id UUID NOT NULL,
    type_code TEXT NOT NULL,
    module TEXT NOT NULL,
    epoch BIGINT NOT NULL,
    PRIMARY KEY(workspace_id,job_id,type_code),
    FOREIGN KEY(workspace_id,job_id) REFERENCES import_job(workspace_id,id),
    FOREIGN KEY(workspace_id,module,epoch) REFERENCES industry_binding(workspace_id,module,epoch)
);
COMMENT ON TABLE industry_import IS '导入预览期间确认的行业类型绑定，变更后须重新预览';
COMMENT ON COLUMN industry_import.workspace_id IS '所属工作空间，不允许跨空间引用';
COMMENT ON COLUMN industry_import.job_id IS '导入任务标识';
COMMENT ON COLUMN industry_import.type_code IS '本批预览涉及的行业类型';
COMMENT ON COLUMN industry_import.module IS '声明该类型的模块';
COMMENT ON COLUMN industry_import.epoch IS '预览时该模块的配置代次';

CREATE TABLE industry_delivery (
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    deliverable_id UUID NOT NULL,
    fields JSONB NOT NULL CHECK(jsonb_typeof(fields)='object'),
    PRIMARY KEY(workspace_id,deliverable_id),
    FOREIGN KEY(workspace_id,deliverable_id) REFERENCES deliverable_version(workspace_id,id)
);
COMMENT ON TABLE industry_delivery IS '制作人提交的行业字段冻结结果，审核和发布时不可替换';
COMMENT ON COLUMN industry_delivery.workspace_id IS '所属工作空间，不允许跨空间引用';
COMMENT ON COLUMN industry_delivery.deliverable_id IS '不可变稿件标识';
COMMENT ON COLUMN industry_delivery.fields IS '行业业务字段名到规范化字符串值的映射，包含原需求匹配条件';

CREATE TABLE industry_check (
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    id UUID NOT NULL,
    version_id UUID,
    deliverable_id UUID,
    module TEXT NOT NULL,
    epoch BIGINT NOT NULL,
    rule TEXT NOT NULL,
    action TEXT NOT NULL CHECK(action IN ('SUBMIT','APPROVE','PUBLISH')),
    actor_id UUID NOT NULL,
    checked_at TIMESTAMPTZ NOT NULL,
    input_digest TEXT NOT NULL,
    module_digest TEXT NOT NULL,
    findings JSONB NOT NULL CHECK(jsonb_typeof(findings)='array'),
    PRIMARY KEY(workspace_id,id),
    CHECK(num_nonnulls(version_id,deliverable_id)=1),
    FOREIGN KEY(workspace_id,module,epoch) REFERENCES industry_binding(workspace_id,module,epoch),
    FOREIGN KEY(workspace_id,version_id) REFERENCES asset_version(workspace_id,id),
    FOREIGN KEY(workspace_id,deliverable_id) REFERENCES deliverable_version(workspace_id,id),
    FOREIGN KEY(workspace_id,actor_id) REFERENCES membership(workspace_id,user_id)
);
COMMENT ON TABLE industry_check IS '随业务动作提交的行业检查记录，不保存原文和许可凭据';
COMMENT ON COLUMN industry_check.workspace_id IS '所属工作空间，不允许跨空间引用';
COMMENT ON COLUMN industry_check.id IS '单次检查记录标识';
COMMENT ON COLUMN industry_check.version_id IS '被检查的资产版本标识，与稿件标识二选一';
COMMENT ON COLUMN industry_check.deliverable_id IS '被检查的制作稿件标识，与版本标识二选一';
COMMENT ON COLUMN industry_check.module IS '执行的模块键';
COMMENT ON COLUMN industry_check.epoch IS '绑定配置代次，关联确切行为版本';
COMMENT ON COLUMN industry_check.rule IS '专业检查稳定键';
COMMENT ON COLUMN industry_check.action IS 'SUBMIT 送审、APPROVE 审核通过、PUBLISH 入库';
COMMENT ON COLUMN industry_check.actor_id IS '触发检查的已授权操作人';
COMMENT ON COLUMN industry_check.checked_at IS '检查时刻，UTC';
COMMENT ON COLUMN industry_check.input_digest IS '行业字段及检查阶段的 SHA-256 十六进制摘要';
COMMENT ON COLUMN industry_check.module_digest IS '实际执行模块的 SHA-256 十六进制摘要';
COMMENT ON COLUMN industry_check.findings IS '问题数组，记录级别、检查项、证据字段、结论码和处理建议，空数组表示未发现问题';
CREATE INDEX industry_version_asset ON industry_version(workspace_id,asset_id);
CREATE INDEX industry_version_binding ON industry_version(workspace_id,module,epoch);
CREATE INDEX industry_check_version ON industry_check(workspace_id,version_id,checked_at) WHERE version_id IS NOT NULL;
