-- 分片按任务独立暂存，不作为可下载文件或资产。仅保留传输期间的内容。
CREATE TABLE upload_job_part (
    workspace_id UUID NOT NULL,
    job_id UUID NOT NULL,
    part_no INTEGER NOT NULL CHECK (part_no BETWEEN 0 AND 4095),
    expected_bytes INTEGER NOT NULL CHECK (expected_bytes BETWEEN 1 AND 4194304),
    expected_sha256 CHAR(64) NOT NULL CHECK (expected_sha256 ~ '^[0-9a-f]{64}$'),
    content BYTEA,
    PRIMARY KEY (workspace_id, job_id, part_no),
    FOREIGN KEY (workspace_id, job_id) REFERENCES upload_job(workspace_id, id) ON DELETE CASCADE,
    CHECK (content IS NULL OR octet_length(content) = expected_bytes)
);
COMMENT ON TABLE upload_job_part IS '仅限本人续传的分片清单与未扫描字节，任务完成、取消、隔离或失败时随事务清除';
COMMENT ON COLUMN upload_job_part.workspace_id IS '上传任务所在工作空间标识，禁止跨空间复用分片';
COMMENT ON COLUMN upload_job_part.job_id IS '准备上传时取得的任务标识，重试生成新任务';
COMMENT ON COLUMN upload_job_part.part_no IS '分片顺序，从 0 开始，最多 4096 片';
COMMENT ON COLUMN upload_job_part.expected_bytes IS '分片预期长度，单位字节，除最后一片外均为 4194304 字节';
COMMENT ON COLUMN upload_job_part.expected_sha256 IS '首次选择时冻结的分片 SHA-256 摘要，64 位小写十六进制，接收和合并时分别核对';
COMMENT ON COLUMN upload_job_part.content IS '服务端核对过长度和摘要的未扫描原始字节，空值表示缺片，不允许直接读取或预览';

CREATE FUNCTION discard_upload_parts() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    DELETE FROM upload_job_part WHERE workspace_id=NEW.workspace_id AND job_id=NEW.id;
    RETURN NEW;
END $$;
COMMENT ON FUNCTION discard_upload_parts() IS '任务离开传输和预检阶段时释放全部暂存分片，包括超时恢复及整批取消';
CREATE TRIGGER discard_finished_upload_parts AFTER UPDATE OF status ON upload_job
FOR EACH ROW WHEN (NEW.status IN ('READY_FOR_CONFIRM','IMPORTED','FAILED','QUARANTINED','CANCELLED') AND NEW.status IS DISTINCT FROM OLD.status)
EXECUTE FUNCTION discard_upload_parts();
