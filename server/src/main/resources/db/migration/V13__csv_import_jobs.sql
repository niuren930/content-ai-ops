-- D2 续：CSV 批量导入任务、字段映射、逐行预览与确认结果，支撑 UP-004 与 UP-005 的批量元数据登记、对账和幂等确认。

CREATE TABLE import_job (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    batch_id UUID NOT NULL,
    status VARCHAR(32) NOT NULL CHECK (status IN ('PREVIEW', 'CONFIRMED')),
    original_name VARCHAR(512) NOT NULL,
    source_size_bytes BIGINT NOT NULL CHECK (source_size_bytes > 0),
    source_sha256 CHAR(64) NOT NULL CHECK (source_sha256 ~ '^[0-9a-f]{64}$'),
    headers_json JSONB NOT NULL DEFAULT '[]'::jsonb,
    mapping_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    total_rows INTEGER NOT NULL CHECK (total_rows > 0),
    created_count INTEGER NOT NULL DEFAULT 0 CHECK (created_count >= 0),
    appended_count INTEGER NOT NULL DEFAULT 0 CHECK (appended_count >= 0),
    linked_count INTEGER NOT NULL DEFAULT 0 CHECK (linked_count >= 0),
    skipped_count INTEGER NOT NULL DEFAULT 0 CHECK (skipped_count >= 0),
    pending_evidence_count INTEGER NOT NULL DEFAULT 0 CHECK (pending_evidence_count >= 0),
    failed_count INTEGER NOT NULL DEFAULT 0 CHECK (failed_count >= 0),
    created_by UUID NOT NULL REFERENCES user_account(id),
    created_at TIMESTAMPTZ NOT NULL,
    confirmed_by UUID REFERENCES user_account(id),
    confirmed_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL,
    lock_version BIGINT NOT NULL DEFAULT 0 CHECK (lock_version >= 0),
    UNIQUE (workspace_id, id),
    FOREIGN KEY (workspace_id, batch_id) REFERENCES upload_batch(workspace_id, id),
    CHECK (created_count + appended_count + linked_count + skipped_count + pending_evidence_count + failed_count
        <= total_rows),
    CHECK (status <> 'CONFIRMED' OR created_count + appended_count + linked_count + skipped_count
        + pending_evidence_count + failed_count = total_rows)
);

COMMENT ON TABLE import_job IS 'CSV 批量导入任务：保存导入文件摘要、表头与字段映射、预览状态及确认后的对账汇总';
COMMENT ON COLUMN import_job.id IS '导入任务主键';
COMMENT ON COLUMN import_job.workspace_id IS '所属工作空间 ID';
COMMENT ON COLUMN import_job.batch_id IS '关联的上传批次 ID，CSV 的 file_key 只能匹配该批次内的文件';
COMMENT ON COLUMN import_job.status IS '导入任务状态：PREVIEW 预览待确认、CONFIRMED 已确认并保留逐行结果';
COMMENT ON COLUMN import_job.original_name IS '上传的 CSV 原始文件名（去除路径与控制字符）';
COMMENT ON COLUMN import_job.source_size_bytes IS 'CSV 源文件字节数，必须大于 0';
COMMENT ON COLUMN import_job.source_sha256 IS 'CSV 源文件内容 SHA-256 摘要（64 位小写十六进制）';
COMMENT ON COLUMN import_job.headers_json IS 'CSV 原始表头列名数组（JSON 字符串数组）';
COMMENT ON COLUMN import_job.mapping_json IS '导入字段映射（JSON 对象）：键为规范目标字段名，值为 CSV 表头列名';
COMMENT ON COLUMN import_job.total_rows IS 'CSV 数据行总数（不含表头与空白行）';
COMMENT ON COLUMN import_job.created_count IS '确认结果：新建草稿资产行数';
COMMENT ON COLUMN import_job.appended_count IS '确认结果：追加草稿版本行数';
COMMENT ON COLUMN import_job.linked_count IS '确认结果：关联已有草稿资产行数（含重复内容关联）';
COMMENT ON COLUMN import_job.skipped_count IS '确认结果：用户跳过行数';
COMMENT ON COLUMN import_job.pending_evidence_count IS '确认结果：已写入草稿但缺少来源或许可证据的行数';
COMMENT ON COLUMN import_job.failed_count IS '确认结果：校验或执行失败行数';
COMMENT ON COLUMN import_job.created_by IS '创建导入任务并执行预览的用户 ID';
COMMENT ON COLUMN import_job.created_at IS '创建时间（带时区）';
COMMENT ON COLUMN import_job.confirmed_by IS '确认导入的用户 ID，未确认时为空';
COMMENT ON COLUMN import_job.confirmed_at IS '确认时间（带时区），未确认时为空';
COMMENT ON COLUMN import_job.updated_at IS '最近更新时间（带时区）';
COMMENT ON COLUMN import_job.lock_version IS '乐观锁版本号，用于并发确认控制';

CREATE INDEX idx_import_job_workspace_created
    ON import_job(workspace_id, created_at DESC, id DESC);
COMMENT ON INDEX idx_import_job_workspace_created IS '导入任务索引：按工作空间倒序查询最近导入';
CREATE INDEX idx_import_job_workspace_batch
    ON import_job(workspace_id, batch_id, created_at DESC, id DESC);
COMMENT ON INDEX idx_import_job_workspace_batch IS '导入任务索引：按上传批次筛选导入记录';
CREATE INDEX idx_import_job_workspace_status
    ON import_job(workspace_id, status, created_at DESC, id DESC);
COMMENT ON INDEX idx_import_job_workspace_status IS '导入任务索引：按状态筛选待确认或已确认导入';

CREATE TABLE import_row (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    import_job_id UUID NOT NULL,
    row_no INTEGER NOT NULL CHECK (row_no >= 1),
    external_key VARCHAR(128) NOT NULL DEFAULT '',
    raw_data JSONB NOT NULL DEFAULT '{}'::jsonb,
    title VARCHAR(512) NOT NULL DEFAULT '',
    type_code VARCHAR(64) NOT NULL DEFAULT '',
    file_key VARCHAR(512) NOT NULL DEFAULT '',
    scenario_code VARCHAR(64) NOT NULL DEFAULT '',
    tags_json JSONB NOT NULL DEFAULT '[]'::jsonb,
    source_label VARCHAR(2000) NOT NULL DEFAULT '',
    license_ref VARCHAR(2000) NOT NULL DEFAULT '',
    valid_from_raw VARCHAR(32) NOT NULL DEFAULT '',
    valid_to_raw VARCHAR(32) NOT NULL DEFAULT '',
    valid_from TIMESTAMPTZ,
    valid_until TIMESTAMPTZ,
    upload_job_id UUID,
    file_object_id UUID,
    matched_file_name VARCHAR(512) NOT NULL DEFAULT '',
    duplicate_candidates_json JSONB NOT NULL DEFAULT '[]'::jsonb,
    missing_fields_json JSONB NOT NULL DEFAULT '[]'::jsonb,
    missing_evidence_json JSONB NOT NULL DEFAULT '[]'::jsonb,
    validation_code VARCHAR(64) NOT NULL DEFAULT '',
    validation_message VARCHAR(1000) NOT NULL DEFAULT '',
    suggested_action VARCHAR(32) NOT NULL DEFAULT ''
        CHECK (suggested_action IN ('', 'CREATE_ASSET', 'APPEND_VERSION', 'LINK_EXISTING', 'SKIP')),
    suggested_result VARCHAR(32) NOT NULL
        CHECK (suggested_result IN ('CREATE_ASSET', 'APPEND_VERSION', 'LINK_EXISTING', 'PENDING_EVIDENCE', 'FAILED')),
    suggested_asset_id UUID,
    chosen_action VARCHAR(32) NOT NULL DEFAULT ''
        CHECK (chosen_action IN ('', 'CREATE_ASSET', 'APPEND_VERSION', 'LINK_EXISTING', 'SKIP')),
    target_asset_id UUID,
    previous_version_id UUID,
    result_status VARCHAR(32) NOT NULL DEFAULT 'PENDING'
        CHECK (result_status IN ('PENDING', 'CREATED', 'APPENDED', 'LINKED', 'SKIPPED', 'PENDING_EVIDENCE', 'FAILED')),
    result_code VARCHAR(64) NOT NULL DEFAULT '',
    result_message VARCHAR(1000) NOT NULL DEFAULT '',
    result_asset_id UUID,
    result_version_id UUID,
    result_file_id UUID,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    UNIQUE (import_job_id, row_no),
    FOREIGN KEY (workspace_id, import_job_id) REFERENCES import_job(workspace_id, id),
    FOREIGN KEY (workspace_id, upload_job_id) REFERENCES upload_job(workspace_id, id),
    FOREIGN KEY (workspace_id, file_object_id) REFERENCES file_object(workspace_id, id),
    FOREIGN KEY (workspace_id, suggested_asset_id) REFERENCES asset(workspace_id, id),
    FOREIGN KEY (workspace_id, result_asset_id) REFERENCES asset(workspace_id, id),
    FOREIGN KEY (workspace_id, result_version_id) REFERENCES asset_version(workspace_id, id),
    FOREIGN KEY (workspace_id, result_file_id) REFERENCES file_object(workspace_id, id)
);

COMMENT ON TABLE import_row IS 'CSV 导入行：保留原始行号、原始列值、匹配文件、逐行建议与确认后的结果对象，用于预览和对账';
COMMENT ON COLUMN import_row.id IS '导入行主键';
COMMENT ON COLUMN import_row.workspace_id IS '所属工作空间 ID';
COMMENT ON COLUMN import_row.import_job_id IS '所属导入任务 ID';
COMMENT ON COLUMN import_row.row_no IS 'CSV 原始物理行号（从 1 开始，表头通常为第 1 行，带引号换行按实际物理行计算）';
COMMENT ON COLUMN import_row.external_key IS '外部业务行键（external_key），可为空；同一导入任务内重复会使后续行失败';
COMMENT ON COLUMN import_row.raw_data IS '原始行数据（JSON 对象）：键为 CSV 原始表头列名，值为该行对应单元格文本';
COMMENT ON COLUMN import_row.title IS '解析后的资产或版本标题，必填且不超过 512 个字符';
COMMENT ON COLUMN import_row.type_code IS '解析后的资料类型编码，必填且只允许 1 至 64 位字母、数字或 ._-';
COMMENT ON COLUMN import_row.file_key IS '解析后的文件键，仅匹配本次上传批次内的文件名，禁止路径或外部地址';
COMMENT ON COLUMN import_row.scenario_code IS '解析后的使用场景编码，可为空；填写时只允许 1 至 64 位字母、数字或 ._-';
COMMENT ON COLUMN import_row.tags_json IS '解析后的标签数组（JSON 字符串数组），由分号、竖线或逗号分隔并去重';
COMMENT ON COLUMN import_row.source_label IS '来源标签文本（source_label），写入版本来源许可声明的来源名称';
COMMENT ON COLUMN import_row.license_ref IS '许可引用编号或出处（license_ref），写入版本来源许可声明的引用字段';
COMMENT ON COLUMN import_row.valid_from_raw IS 'CSV 中原始有效期开始日期文本（yyyy-MM-dd），用于错误定位';
COMMENT ON COLUMN import_row.valid_to_raw IS 'CSV 中原始有效期结束日期文本（yyyy-MM-dd），用于错误定位';
COMMENT ON COLUMN import_row.valid_from IS '按工作空间时区解析后的许可生效时间（UTC 带时区时间戳）';
COMMENT ON COLUMN import_row.valid_until IS '按工作空间时区解析后的许可结束上限（UTC 带时区时间戳）；结束日包含当天，取次日零点';
COMMENT ON COLUMN import_row.upload_job_id IS '匹配到的上传任务 ID，未匹配时为空';
COMMENT ON COLUMN import_row.file_object_id IS '匹配到的文件对象 ID，供确认登记复用，未匹配时为空';
COMMENT ON COLUMN import_row.matched_file_name IS '匹配到的上传任务规范化文件名快照，未匹配时为空字符串';
COMMENT ON COLUMN import_row.duplicate_candidates_json IS '重复候选资产数组（JSON）：含 assetId、title、status 和 reason（DUPLICATE_CONTENT 同摘要或 SAME_TITLE 同名异文）';
COMMENT ON COLUMN import_row.missing_fields_json IS '缺少的必填字段名数组（JSON 字符串数组），如 title、type_code、file_key';
COMMENT ON COLUMN import_row.missing_evidence_json IS '缺少的来源或许可证据字段名数组（JSON 字符串数组），如 source_label、license_ref、valid_from、valid_to';
COMMENT ON COLUMN import_row.validation_code IS '预览校验失败原因代码，如 MISSING_FIELD、INVALID_FIELD、FILE_NOT_FOUND、DUPLICATE_FILE_KEY；通过时为空字符串';
COMMENT ON COLUMN import_row.validation_message IS '预览校验失败的中文说明，通过时为空字符串';
COMMENT ON COLUMN import_row.suggested_action IS '预览建议的写入动作：CREATE_ASSET 新建资产、APPEND_VERSION 追加版本、LINK_EXISTING 关联已有资产、SKIP 跳过；校验失败时为空字符串';
COMMENT ON COLUMN import_row.suggested_result IS '预览建议结果：CREATE_ASSET、APPEND_VERSION、LINK_EXISTING、PENDING_EVIDENCE 待补证据、FAILED 失败';
COMMENT ON COLUMN import_row.suggested_asset_id IS '预览建议的目标资产 ID（同摘要或同名草稿候选），没有时为空';
COMMENT ON COLUMN import_row.chosen_action IS '确认时实际采用的动作；未确认时为空字符串';
COMMENT ON COLUMN import_row.target_asset_id IS '确认时用户选择或默认采用的目标资产 ID，用于重复确认一致性校验，不建立外键以保留失败请求原值';
COMMENT ON COLUMN import_row.previous_version_id IS '确认追加版本时指定的前序版本 ID，可为空，用于重复确认一致性校验';
COMMENT ON COLUMN import_row.result_status IS '确认结果状态：PENDING 未确认、CREATED 已新建资产、APPENDED 已追加版本、LINKED 已关联资产、SKIPPED 已跳过、PENDING_EVIDENCE 已建草稿待补证据、FAILED 失败';
COMMENT ON COLUMN import_row.result_code IS '确认结果代码，如 SKIPPED、CREATED、PENDING_EVIDENCE 或失败原因代码；未确认或成功无附加代码时为空字符串';
COMMENT ON COLUMN import_row.result_message IS '面向用户的确认结果说明或失败原因，未确认时为空字符串';
COMMENT ON COLUMN import_row.result_asset_id IS '确认后创建或关联的资产 ID，未写入或失败时为空';
COMMENT ON COLUMN import_row.result_version_id IS '确认后创建的草稿版本 ID，仅追加版本或新建资产带版本时非空';
COMMENT ON COLUMN import_row.result_file_id IS '确认登记引用的文件对象 ID，未写入或失败时为空';
COMMENT ON COLUMN import_row.created_at IS '创建时间（带时区）';
COMMENT ON COLUMN import_row.updated_at IS '最近更新时间（带时区）';

CREATE INDEX idx_import_row_job_no
    ON import_row(workspace_id, import_job_id, row_no);
COMMENT ON INDEX idx_import_row_job_no IS '导入行索引：按导入任务和原始行号顺序读取逐行预览与结果';
