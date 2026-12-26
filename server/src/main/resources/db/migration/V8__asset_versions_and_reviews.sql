-- 版本内容和文件引用冻结；历史资产不自动认定为已审核版本。
CREATE TABLE asset_version (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL,
    asset_id UUID NOT NULL,
    version_number INTEGER NOT NULL CHECK (version_number > 0),
    previous_version_id UUID,
    request_key UUID NOT NULL,
    content JSONB NOT NULL,
    created_by UUID NOT NULL REFERENCES user_account(id),
    created_at TIMESTAMPTZ NOT NULL,
    status VARCHAR(32) NOT NULL CHECK (status IN ('DRAFT','IN_REVIEW','CHANGES_REQUESTED','APPROVED','PUBLISHED','WITHDRAWN')),
    license_status VARCHAR(32) NOT NULL CHECK (license_status IN ('UNKNOWN','VERIFIED','DENIED','REVOKED')),
    reviewer_id UUID REFERENCES user_account(id),
    review_comment VARCHAR(2000),
    publication JSONB,
    lock_version BIGINT NOT NULL DEFAULT 0 CHECK (lock_version >= 0),
    UNIQUE (workspace_id, id),
    UNIQUE (workspace_id, asset_id, id),
    UNIQUE (workspace_id, asset_id, version_number),
    UNIQUE (workspace_id, asset_id, created_by, request_key),
    FOREIGN KEY (workspace_id, asset_id) REFERENCES asset(workspace_id, id),
    FOREIGN KEY (workspace_id, asset_id, previous_version_id) REFERENCES asset_version(workspace_id, asset_id, id),
    CHECK (reviewer_id IS NULL OR reviewer_id <> created_by)
);
CREATE TABLE asset_version_file (
    workspace_id UUID NOT NULL,
    version_id UUID NOT NULL,
    file_id UUID NOT NULL,
    PRIMARY KEY (workspace_id, version_id, file_id),
    FOREIGN KEY (workspace_id, version_id) REFERENCES asset_version(workspace_id, id),
    FOREIGN KEY (workspace_id, file_id) REFERENCES file_object(workspace_id, id)
);
CREATE INDEX idx_version_file_content ON asset_version_file(workspace_id, file_id);
ALTER TABLE asset ADD COLUMN current_version_id UUID;
ALTER TABLE asset ADD CONSTRAINT asset_current_version_fk
    FOREIGN KEY (workspace_id, id, current_version_id) REFERENCES asset_version(workspace_id, asset_id, id);
COMMENT ON COLUMN asset.current_version_id IS '当前正式版本指针；新草稿和退回不变更，撤回或许可撤销时清除，不自动退回旧版本';
CREATE TABLE asset_version_decision (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL,
    version_id UUID NOT NULL,
    actor_id UUID NOT NULL REFERENCES user_account(id),
    decision VARCHAR(32) NOT NULL CHECK (decision IN ('APPROVED','CHANGES_REQUESTED','LICENSE_VERIFIED','LICENSE_DENIED','LICENSE_REVOKED','WITHDRAWN')),
    reason VARCHAR(2000) NOT NULL,
    checks JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL,
    FOREIGN KEY (workspace_id, version_id) REFERENCES asset_version(workspace_id, id)
);
ALTER TABLE file_object DROP CONSTRAINT file_object_upload_status_check;
ALTER TABLE file_object ADD CONSTRAINT file_object_upload_status_check CHECK (upload_status IN ('UPLOADED','IMPORTED'));
COMMENT ON TABLE asset_version IS '不可变内容版本；状态和许可核验与内容快照分离';
COMMENT ON COLUMN asset_version.id IS '内容版本主键，由应用生成 UUID';
COMMENT ON COLUMN asset_version.workspace_id IS '所属工作空间 ID，所有版本查询和关联均须限定空间';
COMMENT ON COLUMN asset_version.asset_id IS '所属内容资产 ID，版本和前序版本必须属于同一空间、同一资产';
COMMENT ON COLUMN asset_version.version_number IS '资产内从 1 开始递增的业务版本号，不同于并发锁版本';
COMMENT ON COLUMN asset_version.previous_version_id IS '前序内容版本 ID，首稿可为空；返工建立新快照，不覆盖前序内容';
COMMENT ON COLUMN asset_version.request_key IS '版本创建幂等键，按空间、资产、创建人唯一；相同键不得提交不同内容';
COMMENT ON COLUMN asset_version.content IS '冻结的内容快照 JSON：标题、类型、标签、文件 ID、来源许可声明和必需验收项；时间统一 UTC ISO 格式';
COMMENT ON COLUMN asset_version.created_by IS '版本制作人用户账户 ID，不能兼任本版本审核人';
COMMENT ON COLUMN asset_version.created_at IS '版本创建时间（带时区）';
COMMENT ON COLUMN asset_version.status IS '版本状态：DRAFT 草稿、IN_REVIEW 待审核、CHANGES_REQUESTED 退回、APPROVED 通过、PUBLISHED 入库、WITHDRAWN 撤回';
COMMENT ON COLUMN asset_version.license_status IS '许可核验状态：UNKNOWN 未知、VERIFIED 已核验、DENIED 不通过、REVOKED 已撤销；独立于内容审核状态';
COMMENT ON COLUMN asset_version.reviewer_id IS '受派审核人用户账户 ID，未送审时可为空；必须不同于制作人';
COMMENT ON COLUMN asset_version.review_comment IS '最近一次内容审核意见；完整决定历史追加至 asset_version_decision';
COMMENT ON COLUMN asset_version.publication IS '正式入库使用范围 JSON：purpose、audience、channel、region、from、until；未入库时为空，时间统一 UTC ISO 格式';
COMMENT ON COLUMN asset_version.lock_version IS '状态和许可核验的乐观锁版本号，每次成功变更递增';
COMMENT ON TABLE asset_version_file IS '冻结版本对应的文件集合，后续上传不修改旧版本';
COMMENT ON COLUMN asset_version_file.workspace_id IS '所属工作空间 ID，版本和文件必须位于同一空间';
COMMENT ON COLUMN asset_version_file.version_id IS '所属冻结内容版本 ID';
COMMENT ON COLUMN asset_version_file.file_id IS '版本引用的文件对象 ID，版本创建后不可替换';
COMMENT ON TABLE asset_version_decision IS '追加的审核与许可核验记录，退回和撤销不覆盖历史';
COMMENT ON COLUMN asset_version_decision.id IS '决定记录主键，由应用生成 UUID';
COMMENT ON COLUMN asset_version_decision.workspace_id IS '所属工作空间 ID，与版本关联时共同校验空间隔离';
COMMENT ON COLUMN asset_version_decision.version_id IS '审核、许可核验或撤回所针对的具体版本 ID';
COMMENT ON COLUMN asset_version_decision.actor_id IS '执行本次决定的用户账户 ID';
COMMENT ON COLUMN asset_version_decision.decision IS '决定类型：APPROVED/CHANGES_REQUESTED/LICENSE_VERIFIED/LICENSE_DENIED/LICENSE_REVOKED/WITHDRAWN';
COMMENT ON COLUMN asset_version_decision.reason IS '审核、许可核验或撤回的原因说明，保留历史且不覆盖';
COMMENT ON COLUMN asset_version_decision.checks IS '本次逐项审核结果 JSON：验收项编码到布尔结果；许可核验和撤回为空对象';
COMMENT ON COLUMN asset_version_decision.created_at IS '本次决定的发生时间（带时区）';
COMMENT ON COLUMN file_object.upload_status IS '文件登记状态：UPLOADED 已上传候选文件、IMPORTED 已确认进入版本登记；不代表已审核或安全放行';
COMMENT ON INDEX idx_version_file_content IS '按工作空间和文件 ID 查询冻结版本关联，用于下载有效性与权限校验';
