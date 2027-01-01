-- 问答模型调用仅保留可核对的运行信息和引用位置，不保存原始问题、原件文字或模型返回文本。
CREATE TABLE knowledge_answer (
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    id UUID NOT NULL,
    actor_id UUID NOT NULL REFERENCES user_account(id),
    model VARCHAR(128) NOT NULL,
    endpoint VARCHAR(256) NOT NULL,
    prompt_version VARCHAR(32) NOT NULL,
    token_limit INTEGER NOT NULL CHECK (token_limit > 0),
    trace_id VARCHAR(128) NOT NULL,
    started_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    status VARCHAR(16) NOT NULL DEFAULT 'STARTED' CHECK (status IN ('STARTED','SELECTED','NO_ANSWER','FAILED','INVALIDATED')),
    sources JSONB NOT NULL DEFAULT '[]'::jsonb,
    selected INTEGER,
    PRIMARY KEY (workspace_id,id),
    CHECK (jsonb_typeof(sources)='array' AND jsonb_array_length(sources)<=5),
    CHECK ((status='SELECTED')=(selected IS NOT NULL)),
    CHECK (selected BETWEEN 1 AND jsonb_array_length(sources))
);
CREATE INDEX knowledge_answer_hour ON knowledge_answer(workspace_id,started_at);
COMMENT ON TABLE knowledge_answer IS '本机模型选择问答引文的调用记录，按空间计量，不保存原问题和原文';
COMMENT ON COLUMN knowledge_answer.workspace_id IS '问答所属工作空间标识，不允许跨空间复用';
COMMENT ON COLUMN knowledge_answer.id IS '一次问答模型调用的唯一标识';
COMMENT ON COLUMN knowledge_answer.actor_id IS '本次登录并提出问题的用户标识';
COMMENT ON COLUMN knowledge_answer.model IS '部署方指定的本机模型名，不含凭据';
COMMENT ON COLUMN knowledge_answer.endpoint IS '仅由运维配置的本机推理地址，不含凭据和查询参数';
COMMENT ON COLUMN knowledge_answer.prompt_version IS '问答选择提示词和候选规则版本，固定温度为 0';
COMMENT ON COLUMN knowledge_answer.token_limit IS '单次模型生成上限，单位为令牌';
COMMENT ON COLUMN knowledge_answer.trace_id IS '调用链追踪标识，不用于授权';
COMMENT ON COLUMN knowledge_answer.started_at IS '预留调用额度的开始时刻，带时区时间戳，按 UTC 记录';
COMMENT ON COLUMN knowledge_answer.status IS 'STARTED 已发起、SELECTED 已选取引文、NO_ANSWER 无可回答证据、FAILED 执行失败、INVALIDATED 来源或权限已变化';
COMMENT ON COLUMN knowledge_answer.sources IS '发往模型的候选定位 JSON 数组，最多五项，包含资产、版本、文件标识、存储修订、提取时刻、首字符位置和长度，位置从 1 开始，单位为 Unicode 码点';
COMMENT ON COLUMN knowledge_answer.selected IS '模型选中的候选序号，从 1 开始，无答案或执行未完成时为空';
