package com.contentaiops.platform.domain.asset;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

/**
 * 内容资产聚合根。
 *
 * <p>状态流转只能通过 {@link #publish()} 和 {@link #withdraw()} 完成，不允许外部直接改状态。
 */
public final class Asset {
    private final UUID id;
    private final UUID workspaceId;
    private String title;
    private AssetStatus status;
    private final OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;
    private final long lockVersion;

    private Asset(
            UUID id,
            UUID workspaceId,
            String title,
            AssetStatus status,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt,
            long lockVersion) {
        this.id = Objects.requireNonNull(id, "id");
        this.workspaceId = Objects.requireNonNull(workspaceId, "workspaceId");
        this.title = requireTitle(title);
        this.status = Objects.requireNonNull(status, "status");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
        this.lockVersion = lockVersion;
    }

    /** 创建一个处于草稿状态的新资产。 */
    public static Asset create(UUID workspaceId, String title, OffsetDateTime now) {
        return new Asset(UUID.randomUUID(), workspaceId, title, AssetStatus.DRAFT, now, now, 0L);
    }

    /** 从持久化数据重建资产。 */
    public static Asset reconstitute(
            UUID id,
            UUID workspaceId,
            String title,
            AssetStatus status,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt,
            long lockVersion) {
        return new Asset(id, workspaceId, title, status, createdAt, updatedAt, lockVersion);
    }

    /** 校验并规范化标题：去除首尾空白，不得为空且不超过 512 个字符。 */
    public static String requireTitle(String title) {
        String normalized = title == null ? "" : title.trim();
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("Asset title must not be blank");
        }
        if (normalized.length() > 512) {
            throw new IllegalArgumentException("Asset title must not exceed 512 characters");
        }
        return normalized;
    }

    /** 发布草稿；非草稿状态不允许发布。 */
    public void publish(OffsetDateTime now) {
        requireStatus(AssetStatus.DRAFT, "publish");
        status = AssetStatus.PUBLISHED;
        updatedAt = Objects.requireNonNull(now, "now");
    }

    /** 下架已发布资产；非已发布状态不允许下架。 */
    public void withdraw(OffsetDateTime now) {
        requireStatus(AssetStatus.PUBLISHED, "withdraw");
        status = AssetStatus.WITHDRAWN;
        updatedAt = Objects.requireNonNull(now, "now");
    }

    /** 重命名资产。 */
    public void rename(String newTitle, OffsetDateTime now) {
        this.title = requireTitle(newTitle);
        this.updatedAt = Objects.requireNonNull(now, "now");
    }

    private void requireStatus(AssetStatus expected, String action) {
        if (status != expected) {
            throw new AssetStateException("Cannot " + action + " asset in status " + status);
        }
    }

    public UUID id() {
        return id;
    }

    public UUID workspaceId() {
        return workspaceId;
    }

    public String title() {
        return title;
    }

    public AssetStatus status() {
        return status;
    }

    public OffsetDateTime createdAt() {
        return createdAt;
    }

    public OffsetDateTime updatedAt() {
        return updatedAt;
    }

    public long lockVersion() {
        return lockVersion;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof Asset asset)) {
            return false;
        }
        return id.equals(asset.id) && workspaceId.equals(asset.workspaceId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, workspaceId);
    }

    @Override
    public String toString() {
        return "Asset[id=" + id + ", workspaceId=" + workspaceId + ", status=" + status + ", title=" + title + "]";
    }
}
