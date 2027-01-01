-- 保留旧正文，不推测历史文件是否含扫描页。空文字层 PDF 在首次启用时补做识别。
ALTER TABLE file_text_index
    ADD COLUMN ocr_attempted BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN ocr_pages JSONB NOT NULL DEFAULT '[]'::jsonb,
    ADD CONSTRAINT file_text_recognition_pages CHECK (
        jsonb_typeof(ocr_pages)='array' AND jsonb_array_length(ocr_pages)<=10
        AND (ocr_attempted OR ocr_pages='[]'::jsonb)
        AND (NOT ocr_attempted OR ((body<>'')=(jsonb_array_length(ocr_pages)>0)))
    );
COMMENT ON COLUMN file_text_index.ocr_attempted IS '当前原件修订是否已尝试本机图像识别，默认否。识别失败或无文字也标记，避免重复补建';
COMMENT ON COLUMN file_text_index.ocr_pages IS '仅识别命中的页面定位数组，最多十项。每项 page 为从 1 开始的原件页码，start 为规范化正文中从 1 开始的 Unicode 字符位置，confidence 为 Tesseract 页内词置信度均值，范围 0 至 100，非识别结果为空数组';
