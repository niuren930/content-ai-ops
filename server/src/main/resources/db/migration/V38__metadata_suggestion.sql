-- 保存运行证据及用量，不存模型原始输出、正文、请求头和凭据。每份结果仅供本人创建修订时引用。
CREATE TABLE metadata_suggestion (
    workspace_id UUID NOT NULL,
    id UUID NOT NULL,
    actor_id UUID NOT NULL REFERENCES user_account(id),
    asset_id UUID NOT NULL,
    version_id UUID NOT NULL,
    file_id UUID NOT NULL,
    storage_revision INTEGER NOT NULL CHECK (storage_revision > 0),
    source_version BIGINT NOT NULL,
    indexed_at TIMESTAMPTZ NOT NULL,
    engine VARCHAR(16) NOT NULL CHECK (engine IN ('RULES','MODEL')),
    model VARCHAR(128) NOT NULL,
    endpoint VARCHAR(256) NOT NULL,
    prompt_version VARCHAR(32) NOT NULL,
    input_chars INTEGER NOT NULL CHECK (input_chars BETWEEN 1 AND 4000),
    token_limit INTEGER NOT NULL,
    trace_id VARCHAR(128) NOT NULL,
    started_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    status VARCHAR(16) NOT NULL DEFAULT 'STARTED' CHECK (status IN ('STARTED','SUCCEEDED','FAILED')),
    evidence JSONB,
    adopted_version_id UUID,
    PRIMARY KEY (workspace_id,id),
    FOREIGN KEY (workspace_id,asset_id,version_id) REFERENCES asset_version(workspace_id,asset_id,id),
    FOREIGN KEY (workspace_id,version_id,file_id) REFERENCES asset_version_file(workspace_id,version_id,file_id),
    FOREIGN KEY (workspace_id,asset_id,adopted_version_id) REFERENCES asset_version(workspace_id,asset_id,id),
    CHECK ((status='SUCCEEDED')=(evidence IS NOT NULL)),
    CHECK (adopted_version_id IS NULL OR status='SUCCEEDED')
);
CREATE INDEX metadata_suggestion_hour ON metadata_suggestion(workspace_id,started_at);
COMMENT ON TABLE metadata_suggestion IS '工作空间内的辅助整理运行与来源定位，用于按小时计量及复核采纳记录，不保存附件正文';
COMMENT ON COLUMN metadata_suggestion.workspace_id IS '来源版本及目标草稿所在工作空间';
COMMENT ON COLUMN metadata_suggestion.id IS '一次整理运行的唯一标识';
COMMENT ON COLUMN metadata_suggestion.actor_id IS '发起整理的用户，仅本人可以采纳';
COMMENT ON COLUMN metadata_suggestion.asset_id IS '来源和修订所属的同一资产';
COMMENT ON COLUMN metadata_suggestion.version_id IS '已核验整理用途的来源版本';
COMMENT ON COLUMN metadata_suggestion.file_id IS '本次选择的唯一版本附件';
COMMENT ON COLUMN metadata_suggestion.storage_revision IS '来源文件存储修订号，从 1 开始';
COMMENT ON COLUMN metadata_suggestion.source_version IS '发起时来源版本的乐观锁号，状态或许可变化后不能再采纳';
COMMENT ON COLUMN metadata_suggestion.indexed_at IS '来源正文提取时间，带时区时间戳，按 UTC 记录，重建后旧建议失效';
COMMENT ON COLUMN metadata_suggestion.engine IS '运行方式，RULES 为本地规则，MODEL 为经配置许可的模型';
COMMENT ON COLUMN metadata_suggestion.model IS '本地规则版本或模型标识，不含密钥';
COMMENT ON COLUMN metadata_suggestion.endpoint IS '部署指定的推理服务来源与路径，本地规则为空，不含查询参数或凭据';
COMMENT ON COLUMN metadata_suggestion.prompt_version IS '提示词和提取参数版本，固定温度为 0';
COMMENT ON COLUMN metadata_suggestion.input_chars IS '送入整理的规范化正文长度，单位为 Unicode 码点，最多 4000';
COMMENT ON COLUMN metadata_suggestion.token_limit IS '单次生成输出上限，单位为令牌，本地规则为 0';
COMMENT ON COLUMN metadata_suggestion.trace_id IS '本次请求的追踪标识，禁止作为授权凭据';
COMMENT ON COLUMN metadata_suggestion.started_at IS '预留调用额度的开始时刻，带时区时间戳，按 UTC 记录';
COMMENT ON COLUMN metadata_suggestion.status IS 'STARTED 已发起未收到结果，SUCCEEDED 生成且复查通过，FAILED 生成或复查失败';
COMMENT ON COLUMN metadata_suggestion.evidence IS '成功时的 JSON 数组，含建议类别、规范化正文起始字符位置、长度与置信度，字符位置从 1 开始，不含正文';
COMMENT ON COLUMN metadata_suggestion.adopted_version_id IS '本人确认登记时生成的新版本，未采纳时为空，不代表已审核或发布';
