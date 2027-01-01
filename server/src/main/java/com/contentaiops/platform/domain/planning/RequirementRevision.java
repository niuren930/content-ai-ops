package com.contentaiops.platform.domain.planning;

import com.contentaiops.platform.domain.asset.BusinessFields;
import com.contentaiops.platform.domain.asset.ContentTypeRule;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** 不可变需求修订，冻结目标数量、资料类型、截止时间和验收项。 */
public record RequirementRevision(
        UUID id,
        UUID workspaceId,
        UUID requirementId,
        int revisionNo,
        String title,
        String typeCode,
        /** 全部条件都须与版本业务字段精确相等。 */
        Map<String, String> matchFields,
        /** 独占时同一批次其他需求不能再使用该资产或同内容副本。 */
        boolean exclusive,
        int quantity,
        boolean required,
        OffsetDateTime deadlineAt,
        List<String> acceptanceItems,
        String changeReason,
        UUID createdBy,
        OffsetDateTime createdAt,
        /** 需求派单和审核均沿用当时的类型定义。 */
        ContentTypeRule typeRule) {

    /** 登记时规范化业务字段并追加必检项，读取快照时不重新套用当前规则。 */
    public RequirementRevision governedBy(ContentTypeRule rule) {
        if (rule == null) return this;
        if (!typeCode.equals(rule.code())) throw new IllegalArgumentException("需求与资料类型不匹配");
        if (rule.industry() != null && !rule.industry().searchable().containsAll(matchFields.keySet()))
            throw new IllegalArgumentException("行业需求只能使用允许筛选的字段");
        return new RequirementRevision(
                id,
                workspaceId,
                requirementId,
                revisionNo,
                title,
                typeCode,
                rule.normalize(matchFields),
                exclusive,
                quantity,
                required,
                deadlineAt,
                rule.requiredChecks(acceptanceItems),
                changeReason,
                createdBy,
                createdAt,
                rule);
    }

    /** 规范化并校验需求修订：校验修订号、标题、资料类型编码、正整数数量、截止时间、验收项及变更原因。 */
    public RequirementRevision {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(requirementId, "requirementId");
        if (revisionNo < 1) throw new IllegalArgumentException("需求修订号必须大于零");
        title = text(title, 512, "需求标题");
        matchFields = BusinessFields.freeze(matchFields);
        if (typeCode == null || !typeCode.matches("[A-Za-z0-9._-]{1,64}")) {
            throw new IllegalArgumentException("资料类型必须是 1 至 64 位字母、数字或 ._- 编码");
        }
        if (quantity < 1) throw new IllegalArgumentException("需求数量必须为正整数");
        // 截止时间、验收项与变更原因统一规范化后冻结，时间统一为 UTC
        if (deadlineAt == null) throw new IllegalArgumentException("需求截止时间不能为空");
        deadlineAt = deadlineAt.withOffsetSameInstant(ZoneOffset.UTC);
        acceptanceItems = normalizeItems(acceptanceItems);
        changeReason = text(changeReason, 1000, "修订原因");
        Objects.requireNonNull(createdBy, "createdBy");
        if (createdAt == null) throw new IllegalArgumentException("修订创建时间不能为空");
        createdAt = createdAt.withOffsetSameInstant(ZoneOffset.UTC);
    }

    /** 创建指定修订号的需求修订快照：生成随机标识并记录操作人与创建时间。 */
    public static RequirementRevision create(
            UUID workspaceId,
            UUID requirementId,
            int revisionNo,
            String title,
            String typeCode,
            Map<String, String> matchFields,
            boolean exclusive,
            int quantity,
            boolean required,
            OffsetDateTime deadlineAt,
            List<String> acceptanceItems,
            String changeReason,
            UUID actorId,
            OffsetDateTime now) {
        return new RequirementRevision(
                UUID.randomUUID(),
                workspaceId,
                requirementId,
                revisionNo,
                title,
                typeCode,
                matchFields,
                exclusive,
                quantity,
                required,
                deadlineAt,
                acceptanceItems,
                changeReason,
                actorId,
                now,
                null);
    }

    /** 返回该修订冻结的验收项编码列表（不可变）。 */
    public List<String> acceptanceItems() {
        return acceptanceItems;
    }

    /** 规范化验收项：必须为 1 至 10 个不重复的大写字母/数字/下划线编码，返回不可变列表。 */
    public static List<String> normalizeItems(List<String> items) {
        List<String> values = items == null ? List.of() : List.copyOf(items);
        // 校验数量区间、去重与编码格式（[A-Z0-9_]{1,40}）
        if (values.isEmpty()
                || values.size() > 10
                || java.util.Set.copyOf(values).size() != values.size()
                || values.stream().anyMatch(item -> item == null || !item.matches("[A-Z0-9_]{1,40}"))) {
            throw new IllegalArgumentException("验收项须为 1 至 10 个不重复的大写编码");
        }
        return values;
    }

    /** 去除首尾空白并校验必填文本非空且长度不超过上限，返回规范化结果。 */
    private static String text(String value, int max, String label) {
        String normalized = value == null ? "" : value.trim();
        if (normalized.isEmpty() || normalized.length() > max) {
            throw new IllegalArgumentException(label + "不能为空且不能超过 " + max + " 个字符");
        }
        return normalized;
    }
}
