package com.contentaiops.platform.domain.asset;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** 文件引用和元数据均不可原地修改，返工以新版本记录。 */
public record VersionContent(
        String title,
        String typeCode,
        Set<String> tags,
        List<UUID> fileIds,
        SourceLicense sourceLicense,
        List<String> acceptanceItems) {
    /** 校验标题、资料类型编码、标签与文件引用约束及验收项编码，并将集合复制为不可变数据。 */
    public VersionContent {
        title = Asset.requireTitle(title);
        // 资料类型编码限定为 1 至 64 位字母、数字或 ._-
        if (typeCode == null || !typeCode.matches("[a-zA-Z0-9._-]{1,64}")) {
            throw new IllegalArgumentException("资料类型必须是 1 至 64 位字母、数字或 ._- 编码");
        }
        // 标签为空时默认无标签，最多 100 项且每项非空且不超过 100 个字符
        tags = tags == null ? Set.of() : Set.copyOf(tags);
        if (tags.size() > 100 || tags.stream().anyMatch(t -> t.isBlank() || t.length() > 100)) {
            throw new IllegalArgumentException("标签最多 100 项，且每项不能为空或超过 100 个字符");
        }
        // 每个版本须引用 1 至 20 个不重复文件
        fileIds = List.copyOf(fileIds);
        if (fileIds.isEmpty() || fileIds.size() > 20 || Set.copyOf(fileIds).size() != fileIds.size()) {
            throw new IllegalArgumentException("每个版本须引用 1 至 20 个不重复文件");
        }
        Objects.requireNonNull(sourceLicense, "来源许可声明不能为空");
        // 未指定验收项时使用默认三项检查
        acceptanceItems = acceptanceItems == null
                ? List.of("CONTENT_CORRECT", "FORMAT_READABLE", "PURPOSE_MATCH")
                : List.copyOf(acceptanceItems);
        if (acceptanceItems.isEmpty()
                || acceptanceItems.size() > 10
                || Set.copyOf(acceptanceItems).size() != acceptanceItems.size()
                || acceptanceItems.stream().anyMatch(item -> !item.matches("[A-Z0-9_]{1,40}"))) {
            throw new IllegalArgumentException("验收项须为 1 至 10 个不重复的大写编码");
        }
    }
}
