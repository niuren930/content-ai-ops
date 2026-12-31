-- 历史 CLEAN 无法证明使用过哪种引擎，明确保留空值，切换真实引擎时重新排队。
ALTER TABLE file_object ADD COLUMN scan_engine VARCHAR(64), ADD COLUMN scanned_at TIMESTAMPTZ;
COMMENT ON COLUMN file_object.scan_engine IS '最近一次完成安全检查的引擎标识，如 clamav、signature-eicar，历史未知或尚未完成为空';
COMMENT ON COLUMN file_object.scanned_at IS '最近一次引擎返回明确检查结论的时刻，带时区按 UTC 存储，未知为空';
