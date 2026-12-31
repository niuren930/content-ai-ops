package com.contentaiops.platform.domain.asset;

import com.contentaiops.platform.domain.DomainMessages;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

/**
 * 内容资产聚合根。
 *
 * <p>状态流转只能通过 {@link #publish(OffsetDateTime)} 和 {@link #withdraw(OffsetDateTime)} 完成，
 * 不允许外部直接改状态。
 */
public final class Asset {
    private final UUID id;
    private final UUID workspaceId;
    private String title;
    private AssetStatus status;
    private final OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;
    private final long lockVersion;
    private final UUID currentVersionId;

    /** 仅通过工厂方法或持久化重建入口创建资产，确保字段经过统一校验。 */
    private Asset(
            UUID id,
            UUID workspaceId,
            String title,
            AssetStatus status,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt,
            long lockVersion,
            UUID currentVersionId) {
        this.id = Objects.requireNonNull(id, "id");
        this.workspaceId = Objects.requireNonNull(workspaceId, "workspaceId");
        this.title = requireTitle(title);
        this.status = Objects.requireNonNull(status, "status");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
        this.lockVersion = lockVersion;
        this.currentVersionId = currentVersionId;
    }

    /** 创建一个处于草稿状态的新资产。 */
    public static Asset create(UUID workspaceId, String title, OffsetDateTime now) {
        return new Asset(UUID.randomUUID(), workspaceId, title, AssetStatus.DRAFT, now, now, 0L, null);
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
        return new Asset(id, workspaceId, title, status, createdAt, updatedAt, lockVersion, null);
    }

    /** 从持久化数据重建资产，并恢复当前生效版本 ID。 */
    public static Asset reconstitute(
            UUID id,
            UUID workspaceId,
            String title,
            AssetStatus status,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt,
            long lockVersion,
            UUID currentVersionId) {
        return new Asset(id, workspaceId, title, status, createdAt, updatedAt, lockVersion, currentVersionId);
    }

    /** 返回资产当前生效版本 ID；尚未绑定版本时为 null。 */
    public UUID currentVersionId() {
        return currentVersionId;
    }

    /** 校验并规范化标题：去除首尾空白，不得为空且不超过 512 个字符。 */
    public static String requireTitle(String title) {
        String normalized = title == null ? "" : title.trim();
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException(DomainMessages.ASSET_TITLE_MUST_NOT_BE_BLANK);
        }
        if (normalized.length() > 512) {
            throw new IllegalArgumentException(DomainMessages.ASSET_TITLE_TOO_LONG);
        }
        return normalized;
    }

    /** 发布草稿；非草稿状态不允许发布。 */
    public void publish(OffsetDateTime now) {
        requireStatus(AssetStatus.DRAFT, DomainMessages.ASSET_PUBLISH_ACTION);
        // 状态校验通过后切换为已发布并刷新更新时间
        status = AssetStatus.PUBLISHED;
        updatedAt = Objects.requireNonNull(now, "now");
    }

    /** 下架已发布资产；非已发布状态不允许下架。 */
    public void withdraw(OffsetDateTime now) {
        requireStatus(AssetStatus.PUBLISHED, DomainMessages.ASSET_WITHDRAW_ACTION);
        // 状态校验通过后切换为已下架并刷新更新时间
        status = AssetStatus.WITHDRAWN;
        updatedAt = Objects.requireNonNull(now, "now");
    }

    /** 仅允许重命名无正式版本的草稿，避免改变正式发布的内容标识。 */
    public void rename(String newTitle, OffsetDateTime now) {
        requireStatus(AssetStatus.DRAFT, "重命名");
        if (currentVersionId != null) throw new AssetStateException("已有正式版本的资产不能重命名");
        this.title = requireTitle(newTitle);
        this.updatedAt = Objects.requireNonNull(now, "now");
    }

    /** 校验当前状态是否允许执行目标流转动作。 */
    private void requireStatus(AssetStatus expected, String action) {
        // 当前状态不符合前置状态时抛出状态异常，阻止非法流转
        if (status != expected) {
            throw new AssetStateException(DomainMessages.assetStateNotAllowed(action, status));
        }
    }

    /** 返回资产 ID。 */
    public UUID id() {
        return id;
    }

    /** 返回资产所属的工作空间 ID。 */
    public UUID workspaceId() {
        return workspaceId;
    }

    /** 返回资产标题。 */
    public String title() {
        return title;
    }

    /** 返回资产生命周期状态。 */
    public AssetStatus status() {
        return status;
    }

    /** 返回资产创建时间。 */
    public OffsetDateTime createdAt() {
        return createdAt;
    }

    /** 返回资产最近更新时间。 */
    public OffsetDateTime updatedAt() {
        return updatedAt;
    }

    /** 返回持久化层使用的乐观锁版本号。 */
    public long lockVersion() {
        return lockVersion;
    }

    /** 按资产 ID 与工作空间 ID 判断两个资产是否为同一聚合。 */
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

    /** 基于资产 ID 与工作空间 ID 生成哈希值。 */
    @Override
    public int hashCode() {
        return Objects.hash(id, workspaceId);
    }

    /** 输出便于排查问题的资产摘要，不包含敏感信息。 */
    @Override
    public String toString() {
        return "Asset[id=" + id + ", workspaceId=" + workspaceId + ", status=" + status + ", title=" + title + "]";
    }
}
