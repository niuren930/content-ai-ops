package com.contentaiops.platform.application.file;

/** 文件上传策略，集中保存单个文件的最大字节数。 */
public record FileUploadPolicy(long maxFileSizeBytes) {
    /** 确保上传上限为正数。 */
    public FileUploadPolicy {
        if (maxFileSizeBytes <= 0) {
            throw new IllegalArgumentException("文件大小上限必须大于 0");
        }
    }
}
