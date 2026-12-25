package com.contentaiops.platform.application.file;

import java.io.InputStream;
import java.util.Objects;

/** 由 HTTP 适配器转换后的文件上传输入，不包含任何 Web 框架类型。 */
public record FileUploadCommand(String originalName, String contentType, long declaredSizeBytes, InputStream content) {
    /** 确保上传流存在，并由应用服务负责关闭。 */
    public FileUploadCommand {
        Objects.requireNonNull(content, "content");
    }
}
