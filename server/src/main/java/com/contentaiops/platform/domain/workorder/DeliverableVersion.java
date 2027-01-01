package com.contentaiops.platform.domain.workorder;

import com.contentaiops.platform.domain.asset.SourceLicense;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;

/** 制作稿件版本；内容、文件摘要、许可和举证冻结，仅审核状态可推进。 */
public record DeliverableVersion(
        UUID id,
        UUID workspaceId,
        UUID workOrderId,
        int submissionNumber,
        UUID requestKey,
        String title,
        List<UUID> fileIds,
        Map<UUID, String> fileDigests,
        SourceLicense sourceLicense,
        Map<String, String> evidence,
        String notes,
        DeliverableStatus status,
        UUID submittedBy,
        OffsetDateTime submittedAt,
        long lockVersion,
        /** 行业稿件随本次提交冻结的完整业务字段，普通稿件为空。 */
        Map<String, String> businessFields) {
    /** 兼容已有未携带行业字段的稿件。 */
    public DeliverableVersion(
            UUID id,
            UUID workspaceId,
            UUID workOrderId,
            int submissionNumber,
            UUID requestKey,
            String title,
            List<UUID> fileIds,
            Map<UUID, String> fileDigests,
            SourceLicense sourceLicense,
            Map<String, String> evidence,
            String notes,
            DeliverableStatus status,
            UUID submittedBy,
            OffsetDateTime submittedAt,
            long lockVersion) {
        this(
                id,
                workspaceId,
                workOrderId,
                submissionNumber,
                requestKey,
                title,
                fileIds,
                fileDigests,
                sourceLicense,
                evidence,
                notes,
                status,
                submittedBy,
                submittedAt,
                lockVersion,
                Map.of());
    }
    /** 只在首次提交时登记字段，审核不可修改。 */
    public DeliverableVersion withFields(Map<String, String> fields) {
        if (status != DeliverableStatus.SUBMITTED || lockVersion != 0 || !businessFields.isEmpty())
            throw new WorkOrderStateException("稿件字段已经冻结");
        return new DeliverableVersion(
                id,
                workspaceId,
                workOrderId,
                submissionNumber,
                requestKey,
                title,
                fileIds,
                fileDigests,
                sourceLicense,
                evidence,
                notes,
                status,
                submittedBy,
                submittedAt,
                lockVersion,
                fields);
    }

    /** 规范化并校验稿件版本：冻结文件列表与 SHA-256 摘要、来源许可和验收证据，校验序号、状态及锁版本。 */
    public DeliverableVersion {
        businessFields = com.contentaiops.platform.domain.asset.BusinessFields.freeze(businessFields);
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(workOrderId, "workOrderId");
        if (submissionNumber < 1) throw new IllegalArgumentException("稿件提交序号必须大于零");
        title = required(title, 512, "稿件标题");
        // 文件列表复制为不可变集合并限制数量，同时禁止重复引用同一文件
        fileIds = List.copyOf(fileIds);
        if (fileIds.isEmpty() || fileIds.size() > 20 || Set.copyOf(fileIds).size() != fileIds.size()) {
            throw new IllegalArgumentException("稿件必须引用 1 至 20 个不重复文件");
        }
        // 校验每个文件摘要均为 64 位小写十六进制 SHA-256 值
        Map<UUID, String> digests = new HashMap<>();
        for (Map.Entry<UUID, String> entry : fileDigests.entrySet()) {
            String digest =
                    entry.getValue() == null ? "" : entry.getValue().trim().toLowerCase(Locale.ROOT);
            if (!digest.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("稿件文件摘要不合法");
            digests.put(Objects.requireNonNull(entry.getKey(), "文件 ID 不能为空"), digest);
        }
        // 摘要键集合必须与文件列表一一对应，缺失或多出均视为不完整提交
        if (!digests.keySet().equals(Set.copyOf(fileIds))) {
            throw new IllegalArgumentException("稿件摘要必须完整对应所有文件");
        }
        fileDigests = Map.copyOf(digests);
        Objects.requireNonNull(sourceLicense, "来源许可声明不能为空");
        if (evidence == null || evidence.isEmpty()) throw new IllegalArgumentException("必须逐项提交验收证据");
        // 逐项规范化验收证据键与值，并冻结为不可变映射
        Map<String, String> normalizedEvidence = new LinkedHashMap<>();
        evidence.forEach(
                (key, value) -> normalizedEvidence.put(required(key, 40, "验收项"), required(value, 1000, "验收证据")));
        evidence = Map.copyOf(normalizedEvidence);
        notes = notes == null ? "" : notes.trim();
        if (notes.length() > 2000) throw new IllegalArgumentException("稿件说明不能超过 2000 个字符");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(submittedBy, "submittedBy");
        submittedAt = Objects.requireNonNull(submittedAt, "submittedAt").withOffsetSameInstant(ZoneOffset.UTC);
        if (lockVersion < 0) throw new IllegalArgumentException("锁版本不能为负");
    }

    /** 创建新的稿件提交版本：验收证据须与制作单验收项一致，初始状态为已提交且锁版本为零。 */
    public static DeliverableVersion create(
            UUID workspaceId,
            UUID workOrderId,
            int submissionNumber,
            UUID requestKey,
            String title,
            List<UUID> fileIds,
            Map<UUID, String> fileDigests,
            SourceLicense sourceLicense,
            Map<String, String> evidence,
            String notes,
            List<String> acceptanceItems,
            UUID submittedBy,
            OffsetDateTime now) {
        // 提交证据的键集合必须覆盖制作单冻结的全部验收项
        if (evidence == null || !evidence.keySet().equals(Set.copyOf(acceptanceItems))) {
            throw new IllegalArgumentException("验收证据必须完整覆盖制作单的全部验收项");
        }
        return new DeliverableVersion(
                UUID.randomUUID(),
                workspaceId,
                workOrderId,
                submissionNumber,
                requestKey,
                title,
                fileIds,
                fileDigests,
                sourceLicense,
                evidence,
                notes,
                DeliverableStatus.SUBMITTED,
                submittedBy,
                now,
                0L);
    }

    /** 推进稿件审核状态：仅已提交版本可审核一次，通过转已通过，否则转已退回，并递增锁版本。 */
    public DeliverableVersion reviewed(boolean approved) {
        // 防止重复审核同一稿件版本
        if (status != DeliverableStatus.SUBMITTED) {
            throw new WorkOrderStateException("该稿件版本已经审核，不能重复决定");
        }
        return new DeliverableVersion(
                id,
                workspaceId,
                workOrderId,
                submissionNumber,
                requestKey,
                title,
                fileIds,
                fileDigests,
                sourceLicense,
                evidence,
                notes,
                approved ? DeliverableStatus.APPROVED : DeliverableStatus.CHANGES_REQUESTED,
                submittedBy,
                submittedAt,
                lockVersion + 1,
                businessFields);
    }

    /** 去除首尾空白并校验必填文本非空且长度不超过上限，返回规范化结果。 */
    private static String required(String value, int max, String label) {
        String normalized = value == null ? "" : value.trim();
        if (normalized.isEmpty() || normalized.length() > max) {
            throw new IllegalArgumentException(label + "不能为空且不能超过 " + max + " 个字符");
        }
        return normalized;
    }
}
