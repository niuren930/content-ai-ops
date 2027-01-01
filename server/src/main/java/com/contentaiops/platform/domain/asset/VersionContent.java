package com.contentaiops.platform.domain.asset;

import java.util.List;
import java.util.Map;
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
        List<String> acceptanceItems,
        /** 冻结版本的行业字段，例如商品编号或教材版次。 */
        Map<String, String> businessFields,
        /** 此版本实际使用的类型与附加检查定义，旧内容为空。 */
        ContentTypeRule typeRule,
        /** 用户确认后的版本摘要，旧版本为空，未配置模型时同样可手工填写。 */
        String summary,
        /** 采纳建议时由应用核对本人的运行记录，只保存标识，不把证据正文写入版本。 */
        UUID suggestionId,
        /** 行业版本创建请求须确认当前绑定，写入时由服务端核对。 */
        Long bindingEpoch) {
    /** 普通类型兼容既有业务调用，行业制作发布使用冻结绑定。 */
    public VersionContent(
            String title,
            String typeCode,
            Set<String> tags,
            List<UUID> fileIds,
            SourceLicense sourceLicense,
            List<String> acceptanceItems,
            Map<String, String> businessFields,
            ContentTypeRule typeRule,
            String summary,
            UUID suggestionId) {
        this(
                title,
                typeCode,
                tags,
                fileIds,
                sourceLicense,
                acceptanceItems,
                businessFields,
                typeRule,
                summary,
                suggestionId,
                typeRule != null && typeRule.industry() != null
                        ? typeRule.industry().epoch()
                        : null);
    }
    /** 强制按读取到的版本进行确认，客户端不能自造类型规则或省略行业代次。 */
    public void requireBinding(ContentTypeRule rule) {
        Long expected =
                rule == null || rule.industry() == null ? null : rule.industry().epoch();
        if (!Objects.equals(expected, bindingEpoch)) throw new AssetStateException("行业规则已变化，请重新读取字段和当前配置版本");
    }
    /** 兼容没有摘要或建议来源的历史调用。 */
    public VersionContent(
            String title,
            String typeCode,
            Set<String> tags,
            List<UUID> fileIds,
            SourceLicense sourceLicense,
            List<String> acceptanceItems,
            Map<String, String> businessFields,
            ContentTypeRule typeRule) {
        this(title, typeCode, tags, fileIds, sourceLicense, acceptanceItems, businessFields, typeRule, null, null);
    }
    /** 仅在版本登记时由服务端应用有效规则；客户端传入的快照不得指定审核要求。 */
    public VersionContent governedBy(ContentTypeRule rule) {
        if (rule == null)
            return new VersionContent(
                    title,
                    typeCode,
                    tags,
                    fileIds,
                    sourceLicense,
                    acceptanceItems,
                    businessFields,
                    null,
                    summary,
                    suggestionId);
        if (!rule.code().equals(typeCode)) throw new IllegalArgumentException("资料类型与版本不匹配");
        // 保留平台三项检查和用户显式追加的检查，禁止用较短的列表绕过配置。
        var checks = new java.util.LinkedHashSet<>(DEFAULT_CHECKS);
        checks.addAll(acceptanceItems);
        return new VersionContent(
                title,
                typeCode,
                tags,
                fileIds,
                sourceLicense,
                rule.requiredChecks(List.copyOf(checks)),
                rule.normalize(businessFields),
                rule,
                summary,
                suggestionId);
    }
    /** 平台版本登记的基础检查。 */
    private static final List<String> DEFAULT_CHECKS = List.of("CONTENT_CORRECT", "FORMAT_READABLE", "PURPOSE_MATCH");

    /** 兼容传入业务字段、未绑定类型修订的调用方。 */
    public VersionContent(
            String title,
            String typeCode,
            Set<String> tags,
            List<UUID> fileIds,
            SourceLicense sourceLicense,
            List<String> acceptanceItems,
            Map<String, String> businessFields) {
        this(title, typeCode, tags, fileIds, sourceLicense, acceptanceItems, businessFields, null);
    }
    /** 兼容尚未声明业务字段的内容创建方。 */
    public VersionContent(
            String title,
            String typeCode,
            Set<String> tags,
            List<UUID> fileIds,
            SourceLicense sourceLicense,
            List<String> acceptanceItems) {
        this(title, typeCode, tags, fileIds, sourceLicense, acceptanceItems, Map.of());
    }
    /** 校验标题、资料类型编码、标签与文件引用约束及验收项编码，并将集合复制为不可变数据。 */
    public VersionContent {
        title = Asset.requireTitle(title);
        if (summary != null) {
            if (summary.length() > 1000 || summary.indexOf(0) >= 0)
                throw new IllegalArgumentException("版本摘要不能超过 1000 个字符或包含空字节");
            summary = summary.isBlank() ? null : summary.strip();
        }
        businessFields = BusinessFields.freeze(businessFields);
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
        acceptanceItems = acceptanceItems == null ? DEFAULT_CHECKS : List.copyOf(acceptanceItems);
        if (acceptanceItems.isEmpty()
                || acceptanceItems.size() > 10
                || Set.copyOf(acceptanceItems).size() != acceptanceItems.size()
                || acceptanceItems.stream().anyMatch(item -> !item.matches("[A-Z0-9_]{1,40}"))) {
            throw new IllegalArgumentException("验收项须为 1 至 10 个不重复的大写编码");
        }
    }
}
