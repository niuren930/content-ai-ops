package com.contentaiops.platform.domain.workorder;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;

/** 不可变稿件审核决定，逐项检查必须完整覆盖冻结验收项。 */
public record DeliverableReview(
        UUID id,
        UUID workspaceId,
        UUID workOrderId,
        UUID deliverableId,
        UUID reviewerId,
        boolean approved,
        String reason,
        Map<String, ReviewCheck> checks,
        OffsetDateTime createdAt) {

    /** 创建稿件审核决定：禁止制作人自审，退回须填原因，审核项须完整匹配稿件冻结的验收证据，批准要求全部通过。 */
    public static DeliverableReview create(
            UUID workspaceId,
            UUID workOrderId,
            DeliverableVersion deliverable,
            UUID reviewerId,
            boolean approved,
            String reason,
            Map<String, ReviewCheck> checks,
            OffsetDateTime now) {
        // 制作人与审核人必须分离
        if (reviewerId.equals(deliverable.submittedBy())) {
            throw new WorkOrderStateException("制作人不能审核自己的稿件");
        }
        String normalizedReason = reason == null ? "" : reason.trim();
        // 退回必须说明原因，审核说明统一限制长度
        if (!approved && normalizedReason.isEmpty()) throw new IllegalArgumentException("退回必须填写原因");
        if (normalizedReason.length() > 2000) throw new IllegalArgumentException("审核说明不能超过 2000 个字符");
        // 审核项键集合必须与稿件提交的验收证据完全一致，不允许漏审或多审
        if (checks == null || !checks.keySet().equals(deliverable.evidence().keySet())) {
            throw new IllegalArgumentException("必须逐项审核制作单冻结的全部验收项");
        }
        Map<String, ReviewCheck> normalized = new LinkedHashMap<>();
        checks.forEach((key, value) -> {
            if (value == null) throw new IllegalArgumentException("每个验收项都必须给出结论");
            // 批准前置条件：任意一项非 PASS 均不可通过
            if (approved && value != ReviewCheck.PASS) {
                throw new IllegalArgumentException("所有验收项通过后才能批准");
            }
            normalized.put(key, value);
        });
        return new DeliverableReview(
                UUID.randomUUID(),
                workspaceId,
                workOrderId,
                deliverable.id(),
                reviewerId,
                approved,
                normalizedReason,
                Map.copyOf(normalized),
                Objects.requireNonNull(now, "now").withOffsetSameInstant(ZoneOffset.UTC));
    }
}
