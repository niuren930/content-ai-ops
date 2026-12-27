package com.contentaiops.platform.domain.file;

import java.util.*;

/**
 * 空间上传限制，未配置时继承部署默认值，保留策略由文件生命周期用例管理。
 * @param allowedExtensions 当前有效的小写扩展名集合；无交集时为空且不允许上传
 * @param maxFileSizeBytes 单文件实际上限，单位为字节
 * @param workspaceQuotaBytes 空间去重后的存储配额，单位为字节
 * @param lockVersion 配置并发版本，零表示默认配置
 */
public record WorkspaceUploadPolicy(
        Set<String> allowedExtensions, long maxFileSizeBytes, long workspaceQuotaBytes, long lockVersion) {
    /** 规范化扩展名并拒绝空白、负数和不合理的容量。 */
    public WorkspaceUploadPolicy {
        if (allowedExtensions == null || maxFileSizeBytes <= 0 || workspaceQuotaBytes <= 0 || lockVersion < 0)
            throw new IllegalArgumentException("上传限制必须提供文件类型、正数容量和有效版本");
        allowedExtensions = allowedExtensions.stream()
                .map(value -> value.trim().toLowerCase(Locale.ROOT).replaceFirst("^\\.", ""))
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        if (allowedExtensions.stream().anyMatch(value -> !value.matches("[a-z0-9]{1,16}")))
            throw new IllegalArgumentException("扩展名只允许字母数字，不含路径或通配符");
    }
}
