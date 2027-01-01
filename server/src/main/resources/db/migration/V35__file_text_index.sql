-- 正文为本地可重建的受保护数据，按空间、原件和存储修订绑定，不通过索引授予权限。
CREATE EXTENSION IF NOT EXISTS pg_trgm;
CREATE TABLE file_text_index (
    workspace_id UUID NOT NULL,
    file_id UUID NOT NULL,
    storage_revision INTEGER NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (status IN ('READY','PARTIAL','EMPTY','TOO_LARGE','RETRY','FAILED')),
    body TEXT NOT NULL CHECK (length(body) <= 1000000),
    attempts INTEGER NOT NULL CHECK (attempts > 0),
    indexed_at TIMESTAMPTZ NOT NULL,
    retry_at TIMESTAMPTZ,
    PRIMARY KEY (workspace_id,file_id),
    FOREIGN KEY (workspace_id,file_id) REFERENCES file_object(workspace_id,id),
    CHECK ((status IN ('READY','PARTIAL')) = (length(body)>0)),
    CHECK ((status='RETRY') = (retry_at IS NOT NULL))
);
COMMENT ON TABLE file_text_index IS '附件正文检索派生数据，同空间同原件只存一份，访问时需重新核对具体资产关联';
COMMENT ON COLUMN file_text_index.workspace_id IS '原件所属工作空间标识，禁止跨空间复用正文';
COMMENT ON COLUMN file_text_index.file_id IS '原件文件标识，必须与工作空间同时匹配';
COMMENT ON COLUMN file_text_index.storage_revision IS '原件存储修订号，从 1 开始，不匹配时不得检索';
COMMENT ON COLUMN file_text_index.status IS 'READY 已提取、PARTIAL 已截断、EMPTY 无可读文字、TOO_LARGE 超出输入上限、RETRY 待重试、FAILED 提取失败';
COMMENT ON COLUMN file_text_index.body IS '提取的受保护纯文本，合并连续空白，最多 100 万字符，无可检索内容时为空串';
COMMENT ON COLUMN file_text_index.attempts IS '当前原件修订已尝试提取的次数，首次为 1';
COMMENT ON COLUMN file_text_index.indexed_at IS '最近一次处理完成时刻，带时区时间戳，按 UTC 记录';
COMMENT ON COLUMN file_text_index.retry_at IS '下次允许重试时刻，带时区时间戳，按 UTC 记录，仅 RETRY 时有值';
CREATE INDEX file_text_index_trgm ON file_text_index USING gin (lower(body) gin_trgm_ops) WHERE status IN ('READY','PARTIAL');
COMMENT ON INDEX file_text_index_trgm IS '正文不区分大小写的字面子串候选索引，授权后按实际内容精确核对';
CREATE INDEX asset_file_by_object ON asset_file(workspace_id,file_object_id,asset_id);
COMMENT ON INDEX asset_file_by_object IS '按空间内原件定位全部资产关联，供正文建索引和授权检索使用';

-- 与原件事务一起删除派生文字，归档恢复或复扫通过后由调度器重新提取。
CREATE FUNCTION discard_file_text() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    DELETE FROM file_text_index WHERE workspace_id=OLD.workspace_id AND file_id=OLD.id;
    RETURN NEW;
END $$;
COMMENT ON FUNCTION discard_file_text() IS '归档、清理、原件变更或安全状态失效时同步清除派生正文';
CREATE TRIGGER discard_unavailable_file_text AFTER UPDATE OF lifecycle_status,security_status,storage_revision,object_key,sha256,mime_type ON file_object
FOR EACH ROW WHEN (NEW.lifecycle_status <> 'ACTIVE' OR NEW.security_status <> 'CLEAN'
    OR NEW.storage_revision <> OLD.storage_revision OR NEW.object_key IS DISTINCT FROM OLD.object_key
    OR NEW.sha256 <> OLD.sha256 OR NEW.mime_type IS DISTINCT FROM OLD.mime_type)
EXECUTE FUNCTION discard_file_text();
