package com.contentaiops.platform.domain.planning;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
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
        int quantity,
        boolean required,
        OffsetDateTime deadlineAt,
        List<String> acceptanceItems,
        String changeReason,
        UUID createdBy,
        OffsetDateTime createdAt) {

    public RequirementRevision {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(requirementId, "requirementId");
        if (revisionNo < 1) throw new IllegalArgumentException("需求修订号必须大于零");
        title = text(title, 512, "需求标题");
        if (typeCode == null || !typeCode.matches("[A-Za-z0-9._-]{1,64}")) {
            throw new IllegalArgumentException("资料类型必须是 1 至 64 位字母、数字或 ._- 编码");
        }
        if (quantity < 1) throw new IllegalArgumentException("需求数量必须为正整数");
        if (deadlineAt == null) throw new IllegalArgumentException("需求截止时间不能为空");
        deadlineAt = deadlineAt.withOffsetSameInstant(ZoneOffset.UTC);
        acceptanceItems = normalizeItems(acceptanceItems);
        changeReason = text(changeReason, 1000, "修订原因");
        Objects.requireNonNull(createdBy, "createdBy");
        if (createdAt == null) throw new IllegalArgumentException("修订创建时间不能为空");
        createdAt = createdAt.withOffsetSameInstant(ZoneOffset.UTC);
    }

    public static RequirementRevision create(
            UUID workspaceId,
            UUID requirementId,
            int revisionNo,
            String title,
            String typeCode,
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
                quantity,
                required,
                deadlineAt,
                acceptanceItems,
                changeReason,
                actorId,
                now);
    }

    public List<String> acceptanceItems() {
        return acceptanceItems;
    }

    public static List<String> normalizeItems(List<String> items) {
        List<String> values = items == null ? List.of() : List.copyOf(items);
        if (values.isEmpty()
                || values.size() > 10
                || java.util.Set.copyOf(values).size() != values.size()
                || values.stream().anyMatch(item -> item == null || !item.matches("[A-Z0-9_]{1,40}"))) {
            throw new IllegalArgumentException("验收项须为 1 至 10 个不重复的大写编码");
        }
        return values;
    }

    private static String text(String value, int max, String label) {
        String normalized = value == null ? "" : value.trim();
        if (normalized.isEmpty() || normalized.length() > max) {
            throw new IllegalArgumentException(label + "不能为空且不能超过 " + max + " 个字符");
        }
        return normalized;
    }
}
