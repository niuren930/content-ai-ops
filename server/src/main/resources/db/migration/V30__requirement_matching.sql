-- 旧修订没有匹配条件，读取时沿用原有按类型匹配、允许复用的行为。新条件随修订追加，制作单沿用原修订引用。
CREATE TABLE requirement_matching (
    workspace_id UUID NOT NULL,
    revision_id UUID NOT NULL,
    match_fields JSONB NOT NULL CHECK (jsonb_typeof(match_fields) = 'object'),
    exclusive BOOLEAN NOT NULL,
    PRIMARY KEY (workspace_id, revision_id),
    FOREIGN KEY (workspace_id, revision_id) REFERENCES planning_requirement_revision(workspace_id, id)
);
COMMENT ON TABLE requirement_matching IS '按工作空间隔离的需求修订匹配条件，随修订冻结，不回写历史版本';
COMMENT ON COLUMN requirement_matching.workspace_id IS '所属工作空间标识，与需求修订的工作空间一致';
COMMENT ON COLUMN requirement_matching.revision_id IS '不可变需求修订标识，制作单按此标识读取派单时的条件';
COMMENT ON COLUMN requirement_matching.match_fields IS '业务字段精确匹配条件 JSON 对象，键为字段名，值为文本，所有键值均匹配才能入选，空对象表示不限制';
COMMENT ON COLUMN requirement_matching.exclusive IS '同一计划批次内是否独占入选内容，true 表示其他需求不能复用同资产或同摘要内容，false 表示可与非独占需求共享';
