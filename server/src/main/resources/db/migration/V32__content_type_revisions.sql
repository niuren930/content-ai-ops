-- 空间管理员追加资料类型定义，不对历史内容或旧需求反推配置。
CREATE TABLE content_type_revision (
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    type_code VARCHAR(64) NOT NULL,
    revision INTEGER NOT NULL CHECK (revision > 0),
    definition JSONB NOT NULL CHECK (jsonb_typeof(definition) = 'object'),
    created_by UUID NOT NULL REFERENCES user_account(id),
    created_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (workspace_id, type_code, revision)
);
COMMENT ON TABLE content_type_revision IS '工作空间资料类型不可变配置，每个编码的最新修订决定新登记规则';
COMMENT ON COLUMN content_type_revision.workspace_id IS '配置所属工作空间标识';
COMMENT ON COLUMN content_type_revision.type_code IS '区分大小写的资料类型编码，停用后保留以解释历史';
COMMENT ON COLUMN content_type_revision.revision IS '同一空间和类型下从 1 开始的配置修订号，也是并发控制版本';
COMMENT ON COLUMN content_type_revision.definition IS '资料类型 JSON 快照，含编码、名称、修订、启用状态、字段名与类型、选项、必填性及附加审核项编码和名称';
COMMENT ON COLUMN content_type_revision.created_by IS '本次修订的管理员账号标识';
COMMENT ON COLUMN content_type_revision.created_at IS '本次修订保存时刻，带时区时间戳，按 UTC 记录';

CREATE TABLE requirement_type_revision (
    workspace_id UUID NOT NULL,
    requirement_revision_id UUID NOT NULL,
    type_code VARCHAR(64) NOT NULL,
    type_revision INTEGER NOT NULL,
    PRIMARY KEY (workspace_id, requirement_revision_id),
    FOREIGN KEY (workspace_id, requirement_revision_id) REFERENCES planning_requirement_revision(workspace_id, id),
    FOREIGN KEY (workspace_id, type_code, type_revision) REFERENCES content_type_revision(workspace_id, type_code, revision)
);
COMMENT ON TABLE requirement_type_revision IS '需求修订与创建时资料类型规则的不可变对应关系，供制作单和发布回放';
COMMENT ON COLUMN requirement_type_revision.workspace_id IS '需求与资料类型共同所属的工作空间标识';
COMMENT ON COLUMN requirement_type_revision.requirement_revision_id IS '冻结的需求修订标识，每个修订最多关联一个类型定义';
COMMENT ON COLUMN requirement_type_revision.type_code IS '冻结时选中的资料类型编码';
COMMENT ON COLUMN requirement_type_revision.type_revision IS '冻结的类型配置修订号，后续修改和停用不影响已派单内容';
