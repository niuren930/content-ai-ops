-- 第十批：统一上传准入、持久化传输阶段和空间限制；V1–V16 保持不变。
CREATE TABLE workspace_upload_policy (
    workspace_id UUID PRIMARY KEY REFERENCES workspace(id),
    extensions VARCHAR(512) NOT NULL,
    max_file_size_bytes BIGINT NOT NULL CHECK(max_file_size_bytes > 0),
    workspace_quota_bytes BIGINT NOT NULL CHECK(workspace_quota_bytes > 0),
    lock_version BIGINT NOT NULL CHECK(lock_version > 0),
    updated_by UUID NOT NULL REFERENCES user_account(id),
    updated_at TIMESTAMPTZ NOT NULL
);
COMMENT ON TABLE workspace_upload_policy IS '空间级上传限制；未配置时继承部署默认值，不能突破部署上限';
COMMENT ON COLUMN workspace_upload_policy.workspace_id IS '所属工作空间标识，也是唯一配置身份';
COMMENT ON COLUMN workspace_upload_policy.extensions IS '允许的文件扩展名列表，以逗号分隔的小写字母数字编码，不含点号和通配符';
COMMENT ON COLUMN workspace_upload_policy.max_file_size_bytes IS '单文件实际字节数上限，单位为字节，正数且受部署上限约束';
COMMENT ON COLUMN workspace_upload_policy.workspace_quota_bytes IS '空间去重后存储总配额，单位为字节，正数且受部署上限约束';
COMMENT ON COLUMN workspace_upload_policy.lock_version IS '策略并发版本，从一开始递增，首次未配置版本为零';
COMMENT ON COLUMN workspace_upload_policy.updated_by IS '最近修改限制的管理员用户标识';
COMMENT ON COLUMN workspace_upload_policy.updated_at IS '最近修改时间，UTC 时刻';
ALTER TABLE upload_batch ADD COLUMN cancelled_at TIMESTAMPTZ;
COMMENT ON TABLE upload_batch IS '上传批次；取消后封闭，不再接受新任务，保留已登记资产与版本';
COMMENT ON COLUMN upload_batch.cancelled_at IS '批次取消并封闭的 UTC 时刻，空值表示仍可追加';
ALTER TABLE upload_job DROP CONSTRAINT upload_job_status_check;
ALTER TABLE upload_job ADD CONSTRAINT upload_job_status_check CHECK(status IN (
    'QUEUED','RETRYING','UPLOADING','UPLOADED','CHECKING','READY_FOR_CONFIRM','IMPORTED','FAILED','QUARANTINED','CANCELLED'));
COMMENT ON COLUMN upload_job.status IS 'QUEUED 待传输、RETRYING 替换重试待传输、UPLOADING 传输中、UPLOADED 完整暂存、CHECKING 预检中、READY_FOR_CONFIRM 待确认、IMPORTED 已登记、FAILED 失败、QUARANTINED 隔离、CANCELLED 取消；不代表审核或许可通过';
CREATE TABLE upload_job_phase (
    id BIGSERIAL PRIMARY KEY,
    workspace_id UUID NOT NULL,
    job_id UUID NOT NULL,
    status VARCHAR(32) NOT NULL,
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY(workspace_id,job_id) REFERENCES upload_job(workspace_id,id)
);
COMMENT ON TABLE upload_job_phase IS '上传任务阶段历史，只追加，保留中间态和失败重试证据';
COMMENT ON COLUMN upload_job_phase.id IS '阶段记录递增序号，单位为条';
COMMENT ON COLUMN upload_job_phase.workspace_id IS '所属工作空间标识，阶段读取与任务权限一致';
COMMENT ON COLUMN upload_job_phase.job_id IS '对应的上传任务身份，重试新建任务并保留原记录';
COMMENT ON COLUMN upload_job_phase.status IS '阶段状态，取值为 QUEUED、RETRYING、UPLOADING、UPLOADED、CHECKING、READY_FOR_CONFIRM、IMPORTED、FAILED、QUARANTINED、CANCELLED；不表示安全或审核结论';
COMMENT ON COLUMN upload_job_phase.recorded_at IS '阶段实际提交记录时间，UTC 时刻';
CREATE INDEX upload_job_phase_order ON upload_job_phase(workspace_id,job_id,id);
COMMENT ON INDEX upload_job_phase_order IS '按空间和任务顺序读取完整上传阶段';
CREATE FUNCTION record_upload_job_phase() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP='INSERT' OR NEW.status IS DISTINCT FROM OLD.status THEN
        INSERT INTO upload_job_phase(workspace_id,job_id,status) VALUES(NEW.workspace_id,NEW.id,NEW.status);
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER upload_job_phase_history AFTER INSERT OR UPDATE ON upload_job
    FOR EACH ROW EXECUTE FUNCTION record_upload_job_phase();

ALTER TABLE upload_job ADD COLUMN transfer_claimed BOOLEAN NOT NULL DEFAULT false;
COMMENT ON COLUMN upload_job.transfer_claimed IS '是否已有内容请求独占接收，默认否；禁止并发内容请求互相覆盖，重试必须新建任务';

COMMENT ON TABLE upload_job IS '独立上传任务，支持准备、传输、预检、确认、隔离、取消和带来源的重试，业务登记仍由人工确认';
