CREATE TABLE file_scan_record (
    workspace_id UUID NOT NULL,
    file_object_id UUID NOT NULL,
    file_revision BIGINT NOT NULL,
    engine VARCHAR(64) NOT NULL,
    outcome VARCHAR(16) NOT NULL CHECK (outcome IN ('CLEAN','INFECTED','SCAN_FAILED')),
    recorded_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (workspace_id, file_object_id, file_revision),
    FOREIGN KEY (workspace_id, file_object_id) REFERENCES file_object(workspace_id, id)
);
COMMENT ON TABLE file_scan_record IS '逐次追加的扫描尝试结果，与文件安全状态同事务写入，不保存正文和引擎原始响应';
COMMENT ON COLUMN file_scan_record.workspace_id IS '文件所属空间标识，按空间隔离';
COMMENT ON COLUMN file_scan_record.file_object_id IS '被检查的文件对象标识，关联本空间原件或墓碑';
COMMENT ON COLUMN file_scan_record.file_revision IS '本次扫描结果提交后的文件乐观锁版本，区分重试和复扫';
COMMENT ON COLUMN file_scan_record.engine IS '检查引擎标识，未声明的适配器在故障时记为 unknown';
COMMENT ON COLUMN file_scan_record.outcome IS '检查结果，CLEAN 未发现风险，INFECTED 发现风险，SCAN_FAILED 检查失败无结论';
COMMENT ON COLUMN file_scan_record.recorded_at IS '记录结论或尝试失败的时刻，带时区按 UTC 存储';
