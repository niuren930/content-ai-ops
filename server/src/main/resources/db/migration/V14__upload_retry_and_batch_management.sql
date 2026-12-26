-- D2 续：上传失败项单项重试的来源关联，支撑 UP-005 与 UP-008 的失败重试、批次取消和队列筛选。

ALTER TABLE upload_job
    ADD COLUMN retry_of_job_id UUID;

COMMENT ON COLUMN upload_job.retry_of_job_id IS '重试来源上传任务 ID：单项重试失败或隔离任务时生成的新任务指向原任务，首次上传为空';

ALTER TABLE upload_job
    ADD CONSTRAINT fk_upload_job_retry_of
        FOREIGN KEY (workspace_id, retry_of_job_id) REFERENCES upload_job(workspace_id, id),
    ADD CONSTRAINT chk_upload_job_retry_of_not_self
        CHECK (retry_of_job_id IS NULL OR retry_of_job_id <> id);

CREATE INDEX idx_upload_job_workspace_retry_of
    ON upload_job(workspace_id, retry_of_job_id)
    WHERE retry_of_job_id IS NOT NULL;

COMMENT ON INDEX idx_upload_job_workspace_retry_of IS '上传任务索引：按原任务查询单项重试生成的任务及其状态';
