-- 准备请求的声明大小用于幂等比对，与服务端重算的实际 size_bytes 分开。
ALTER TABLE upload_job ADD COLUMN declared_size_bytes BIGINT CHECK(declared_size_bytes >= 0);
COMMENT ON TABLE upload_job IS '独立上传任务，保留准备请求元数据与可信预检结果，业务登记仍需人工确认';
COMMENT ON COLUMN upload_job.declared_size_bytes IS '准备请求冻结的客户端声明大小，单位为字节，仅作幂等比对和提前拒绝参考；旧任务为空，实际大小由服务端重新计算';
