-- PostgreSQL 16 原生数组保存单位向量，默认关闭。索引不复制正文，片段按原文位置取回。
CREATE TABLE semantic_index (
    workspace_id UUID NOT NULL,
    version_id UUID NOT NULL,
    file_id UUID NOT NULL,
    revision INTEGER NOT NULL CHECK (revision > 0),
    indexed_at TIMESTAMPTZ NOT NULL,
    profile TEXT NOT NULL,
    next_start INTEGER NOT NULL CHECK (next_start > 0),
    ready BOOLEAN NOT NULL,
    failures INTEGER NOT NULL DEFAULT 0 CHECK (failures >= 0),
    retry_at TIMESTAMPTZ,
    PRIMARY KEY (workspace_id, version_id, file_id),
    FOREIGN KEY (workspace_id, version_id, file_id) REFERENCES asset_version_file(workspace_id, version_id, file_id) ON DELETE CASCADE,
    FOREIGN KEY (workspace_id, file_id) REFERENCES file_text_index(workspace_id, file_id) ON DELETE CASCADE,
    CHECK ((failures > 0) = (retry_at IS NOT NULL) AND (NOT ready OR failures = 0))
);
COMMENT ON TABLE semantic_index IS '当前正式版附件的语义索引代次与构建进度，全部完成后才可查询';
COMMENT ON COLUMN semantic_index.workspace_id IS '所属工作空间，所有关联均须同空间';
COMMENT ON COLUMN semantic_index.version_id IS '许可已核验并明确允许语义索引的正式版本标识';
COMMENT ON COLUMN semantic_index.file_id IS '对应版本冻结的原件标识';
COMMENT ON COLUMN semantic_index.revision IS '文件存储修订号，从一开始';
COMMENT ON COLUMN semantic_index.indexed_at IS '派生正文的提取时刻，带时区，按 UTC 记录';
COMMENT ON COLUMN semantic_index.profile IS '索引代次标识，含切分规则版本、部署端点、模型代号和维度，不含凭据';
COMMENT ON COLUMN semantic_index.next_start IS '下批首片在规范化正文中的位置，单位为 Unicode 码点，从一开始，全部完成时为正文长度加一';
COMMENT ON COLUMN semantic_index.ready IS '全部片段是否已提交，否表示构建中或等待重试';
COMMENT ON COLUMN semantic_index.failures IS '当前批连续失败次数，成功后清零';
COMMENT ON COLUMN semantic_index.retry_at IS '失败后下次允许重试的时刻，带时区，按 UTC 记录，无失败时为空';

CREATE TABLE semantic_chunk (
    workspace_id UUID NOT NULL,
    version_id UUID NOT NULL,
    file_id UUID NOT NULL,
    start_at INTEGER NOT NULL CHECK (start_at > 0),
    embedding REAL[] NOT NULL CHECK (array_ndims(embedding)=1 AND cardinality(embedding) BETWEEN 1 AND 4096 AND array_position(embedding,NULL) IS NULL),
    PRIMARY KEY (workspace_id, version_id, file_id, start_at),
    FOREIGN KEY (workspace_id, version_id, file_id) REFERENCES semantic_index(workspace_id, version_id, file_id) ON DELETE CASCADE
);
COMMENT ON TABLE semantic_chunk IS '受保护的正文片段向量，按父索引代次成组生效与清除';
COMMENT ON COLUMN semantic_chunk.workspace_id IS '所属工作空间标识';
COMMENT ON COLUMN semantic_chunk.version_id IS '当前正式版本标识，不能跨版本复用';
COMMENT ON COLUMN semantic_chunk.file_id IS '原件标识，须与父索引一致';
COMMENT ON COLUMN semantic_chunk.start_at IS '正文起始位置，从一开始，单位为 Unicode 码点，每段最多 240 个码点';
COMMENT ON COLUMN semantic_chunk.embedding IS '本机模型返回并归一化的实数向量，维度由部署固定，最多 4096 维';

CREATE TABLE embedding_call (
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    id UUID NOT NULL,
    actor_id UUID REFERENCES user_account(id),
    profile TEXT NOT NULL,
    inputs INTEGER NOT NULL CHECK (inputs BETWEEN 1 AND 4),
    started_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (workspace_id,id)
);
CREATE INDEX embedding_call_hour ON embedding_call(workspace_id, started_at);
COMMENT ON TABLE embedding_call IS '本机向量请求额度预留，包含失败调用，不记录问题、原文或向量响应';
COMMENT ON COLUMN embedding_call.workspace_id IS '计量工作空间标识';
COMMENT ON COLUMN embedding_call.id IS '单次调用标识';
COMMENT ON COLUMN embedding_call.actor_id IS '查询人标识，后台构建索引时为空，后台与前台独立计量';
COMMENT ON COLUMN embedding_call.profile IS '本次向量请求的索引代次标识，不包含凭据';
COMMENT ON COLUMN embedding_call.inputs IS '一次请求的输入条数，查询为一，后台每批一至四段';
COMMENT ON COLUMN embedding_call.started_at IS '额度预留时刻，带时区，按 UTC 记录，统计滚动一小时内次数';

CREATE FUNCTION discard_version_vectors() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    DELETE FROM semantic_index WHERE workspace_id=OLD.workspace_id AND version_id=OLD.id;
    RETURN NEW;
END $$;
COMMENT ON FUNCTION discard_version_vectors() IS '版本退出正式状态、许可变化或使用范围变化时，同事务清除该版向量';
CREATE TRIGGER discard_version_vectors AFTER UPDATE OF status,license_status,content,publication ON asset_version
FOR EACH ROW WHEN (OLD.status='PUBLISHED' AND (NEW.status<>'PUBLISHED' OR NEW.license_status<>'VERIFIED'
    OR NEW.content IS DISTINCT FROM OLD.content OR NEW.publication IS DISTINCT FROM OLD.publication)) EXECUTE FUNCTION discard_version_vectors();

CREATE FUNCTION discard_asset_vectors() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    DELETE FROM semantic_index WHERE workspace_id=OLD.workspace_id AND version_id=OLD.current_version_id;
    RETURN NEW;
END $$;
COMMENT ON FUNCTION discard_asset_vectors() IS '资产撤回或换版时同事务清除原正式版向量';
CREATE TRIGGER discard_asset_vectors AFTER UPDATE OF current_version_id,status ON asset
FOR EACH ROW WHEN (OLD.current_version_id IS NOT NULL AND (OLD.current_version_id IS DISTINCT FROM NEW.current_version_id OR NEW.status='WITHDRAWN'))
EXECUTE FUNCTION discard_asset_vectors();
