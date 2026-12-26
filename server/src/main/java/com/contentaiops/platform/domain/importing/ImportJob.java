package com.contentaiops.platform.domain.importing;

import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * CSV 批量导入任务聚合根。
 *
 * <p>创建时生成不可变表头、字段映射与逐行预览；确认时通过 {@link #confirm} 锁定汇总与确认人，重复确认由应用层返回首次结果。
 */
public final class ImportJob {
    private static final Pattern SHA256_PATTERN = Pattern.compile("^[0-9a-f]{64}$");

    private final UUID id;
    private final UUID workspaceId;
    private final UUID batchId;
    private ImportJobStatus status;
    private final String originalName;
    private final long sourceSizeBytes;
    private final String sourceSha256;
    private final List<String> headers;
    private final Map<String, String> mapping;
    private final int totalRows;
    private ImportSummary summary;
    private final UUID createdBy;
    private final OffsetDateTime createdAt;
    private UUID confirmedBy;
    private OffsetDateTime confirmedAt;
    private OffsetDateTime updatedAt;
    private long lockVersion;

    /** 仅通过工厂或持久化重建入口创建导入任务，统一校验摘要、行数与状态字段。 */
    private ImportJob(
            UUID id,
            UUID workspaceId,
            UUID batchId,
            ImportJobStatus status,
            String originalName,
            long sourceSizeBytes,
            String sourceSha256,
            List<String> headers,
            Map<String, String> mapping,
            int totalRows,
            ImportSummary summary,
            UUID createdBy,
            OffsetDateTime createdAt,
            UUID confirmedBy,
            OffsetDateTime confirmedAt,
            OffsetDateTime updatedAt,
            long lockVersion) {
        this.id = Objects.requireNonNull(id, "id");
        this.workspaceId = Objects.requireNonNull(workspaceId, "workspaceId");
        this.batchId = Objects.requireNonNull(batchId, "batchId");
        this.status = Objects.requireNonNull(status, "status");
        String name = originalName == null ? "" : originalName.trim();
        if (name.isEmpty() || name.length() > 512) {
            throw new IllegalArgumentException("导入文件名不能为空且不能超过 512 个字符");
        }
        this.originalName = name;
        if (sourceSizeBytes <= 0) {
            throw new IllegalArgumentException("导入文件大小必须大于 0");
        }
        this.sourceSizeBytes = sourceSizeBytes;
        String digest = sourceSha256 == null ? "" : sourceSha256.trim().toLowerCase();
        if (!SHA256_PATTERN.matcher(digest).matches()) {
            throw new IllegalArgumentException("导入文件摘要必须为 64 位小写十六进制");
        }
        this.sourceSha256 = digest;
        if (headers == null || headers.isEmpty()) {
            throw new IllegalArgumentException("导入文件表头不能为空");
        }
        this.headers = List.copyOf(headers);
        if (mapping == null || mapping.isEmpty()) {
            throw new IllegalArgumentException("导入字段映射不能为空");
        }
        Map<String, String> copied = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : mapping.entrySet()) {
            if (entry.getKey() == null
                    || entry.getKey().isBlank()
                    || entry.getValue() == null
                    || entry.getValue().isBlank()) {
                throw new IllegalArgumentException("导入字段映射不能包含空目标字段或空列名");
            }
            copied.put(entry.getKey(), entry.getValue());
        }
        this.mapping = Collections.unmodifiableMap(copied);
        if (totalRows <= 0) {
            throw new IllegalArgumentException("导入行数必须大于 0");
        }
        this.totalRows = totalRows;
        this.summary = Objects.requireNonNull(summary, "summary");
        if (status == ImportJobStatus.PREVIEW && summary.total() != 0) {
            throw new IllegalArgumentException("预览状态的导入任务不能包含确认汇总");
        }
        if (status == ImportJobStatus.CONFIRMED) {
            if (summary.total() != totalRows) {
                throw new IllegalArgumentException("导入确认汇总必须等于输入行数");
            }
            if (confirmedBy == null || confirmedAt == null) {
                throw new IllegalArgumentException("已确认导入任务必须记录确认人与确认时间");
            }
        }
        this.createdBy = Objects.requireNonNull(createdBy, "createdBy");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        this.confirmedBy = confirmedBy;
        this.confirmedAt = confirmedAt;
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
        if (lockVersion < 0) {
            throw new IllegalArgumentException("乐观锁版本号不能为负数");
        }
        this.lockVersion = lockVersion;
    }

    /** 创建等待用户确认的导入预览任务。 */
    public static ImportJob preview(
            UUID workspaceId,
            UUID batchId,
            String originalName,
            long sourceSizeBytes,
            String sourceSha256,
            List<String> headers,
            Map<String, String> mapping,
            int totalRows,
            UUID createdBy,
            OffsetDateTime now) {
        return new ImportJob(
                UUID.randomUUID(),
                workspaceId,
                batchId,
                ImportJobStatus.PREVIEW,
                originalName,
                sourceSizeBytes,
                sourceSha256,
                headers,
                mapping,
                totalRows,
                ImportSummary.empty(),
                createdBy,
                now,
                null,
                null,
                now,
                0L);
    }

    /** 从持久化数据重建导入任务。 */
    public static ImportJob reconstitute(
            UUID id,
            UUID workspaceId,
            UUID batchId,
            ImportJobStatus status,
            String originalName,
            long sourceSizeBytes,
            String sourceSha256,
            List<String> headers,
            Map<String, String> mapping,
            int totalRows,
            ImportSummary summary,
            UUID createdBy,
            OffsetDateTime createdAt,
            UUID confirmedBy,
            OffsetDateTime confirmedAt,
            OffsetDateTime updatedAt,
            long lockVersion) {
        return new ImportJob(
                id,
                workspaceId,
                batchId,
                status,
                originalName,
                sourceSizeBytes,
                sourceSha256,
                headers,
                mapping,
                totalRows,
                summary,
                createdBy,
                createdAt,
                confirmedBy,
                confirmedAt,
                updatedAt,
                lockVersion);
    }

    /** 确认导入任务并记录对账汇总；汇总总数必须等于输入行数。 */
    public void confirm(ImportSummary summary, UUID actorId, OffsetDateTime now) {
        if (status == ImportJobStatus.CONFIRMED) {
            throw new ImportJobStateException("导入任务已确认，不能重复写入");
        }
        Objects.requireNonNull(summary, "summary");
        if (summary.total() != totalRows) {
            throw new IllegalArgumentException("导入确认汇总必须等于输入行数");
        }
        this.summary = summary;
        this.status = ImportJobStatus.CONFIRMED;
        this.confirmedBy = Objects.requireNonNull(actorId, "actorId");
        this.confirmedAt = Objects.requireNonNull(now, "now");
        this.updatedAt = now;
        this.lockVersion = lockVersion + 1;
    }

    /** 返回导入任务 ID。 */
    public UUID id() {
        return id;
    }

    /** 返回所属工作空间 ID。 */
    public UUID workspaceId() {
        return workspaceId;
    }

    /** 返回关联的上传批次 ID。 */
    public UUID batchId() {
        return batchId;
    }

    /** 返回导入任务状态。 */
    public ImportJobStatus status() {
        return status;
    }

    /** 返回 CSV 原始文件名。 */
    public String originalName() {
        return originalName;
    }

    /** 返回 CSV 源文件字节数。 */
    public long sourceSizeBytes() {
        return sourceSizeBytes;
    }

    /** 返回 CSV 源文件 SHA-256 摘要。 */
    public String sourceSha256() {
        return sourceSha256;
    }

    /** 返回 CSV 原始表头列表。 */
    public List<String> headers() {
        return headers;
    }

    /** 返回目标字段到 CSV 列名的映射。 */
    public Map<String, String> mapping() {
        return mapping;
    }

    /** 返回数据行总数。 */
    public int totalRows() {
        return totalRows;
    }

    /** 返回确认汇总计数。 */
    public ImportSummary summary() {
        return summary;
    }

    /** 返回创建导入任务的用户 ID。 */
    public UUID createdBy() {
        return createdBy;
    }

    /** 返回创建时间。 */
    public OffsetDateTime createdAt() {
        return createdAt;
    }

    /** 返回确认导入的用户 ID，未确认时为空。 */
    public UUID confirmedBy() {
        return confirmedBy;
    }

    /** 返回确认时间，未确认时为空。 */
    public OffsetDateTime confirmedAt() {
        return confirmedAt;
    }

    /** 返回最近更新时间。 */
    public OffsetDateTime updatedAt() {
        return updatedAt;
    }

    /** 返回乐观锁版本号。 */
    public long lockVersion() {
        return lockVersion;
    }
}
