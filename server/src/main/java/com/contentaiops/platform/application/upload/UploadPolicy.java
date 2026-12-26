package com.contentaiops.platform.application.upload;

import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** 上传策略：控制允许的扩展名白名单与单个工作空间的存储配额。 */
public record UploadPolicy(Set<String> allowedExtensions, long workspaceQuotaBytes) {
    /** 规范化扩展名集合并校验配额必须为正数。 */
    public UploadPolicy {
        if (allowedExtensions == null || allowedExtensions.isEmpty()) {
            throw new IllegalArgumentException("允许上传的文件扩展名不能为空");
        }
        allowedExtensions = allowedExtensions.stream()
                .filter(value -> value != null)
                .map(value -> value.trim().toLowerCase(Locale.ROOT))
                .map(value -> value.startsWith(".") ? value.substring(1) : value)
                .filter(value -> !value.isBlank())
                .collect(Collectors.toUnmodifiableSet());
        if (allowedExtensions.isEmpty()) {
            throw new IllegalArgumentException("允许上传的文件扩展名不能为空");
        }
        if (workspaceQuotaBytes <= 0) {
            throw new IllegalArgumentException("工作空间存储配额必须大于 0");
        }
    }

    /** 判断扩展名是否在允许白名单内，扩展名不含点号且忽略大小写。 */
    public boolean allowsExtension(String extension) {
        return extension != null && allowedExtensions.contains(extension.trim().toLowerCase(Locale.ROOT));
    }

    /** 返回排序后的允许扩展名文案，用于错误提示和界面展示。 */
    public String allowedExtensionText() {
        return String.join("、", new TreeSet<>(allowedExtensions));
    }
}
