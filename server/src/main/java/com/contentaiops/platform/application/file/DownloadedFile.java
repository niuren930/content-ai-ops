package com.contentaiops.platform.application.file;

import com.contentaiops.platform.domain.file.ContentFile;
import java.io.InputStream;
import java.util.Objects;

/** 文件下载用例结果，包含元数据与已打开的内容流。 */
public record DownloadedFile(ContentFile file, InputStream content) {
    /** 确保下载流存在，并由 HTTP 响应写出后关闭。 */
    public DownloadedFile {
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(content, "content");
    }
}
