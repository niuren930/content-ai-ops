package com.contentaiops.platform.domain.distribution;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.UUID;

/** 发布清单聚合：当前修订可追加历史，锁定后内容不可原地修改。 */
public record Release(
        UUID id,
        UUID workspaceId,
        UUID planId,
        ReleaseStatus status,
        int currentRevisionNo,
        UUID requestKey,
        UUID createdBy,
        OffsetDateTime createdAt,
        UUID updatedBy,
        OffsetDateTime updatedAt,
        long lockVersion) {

    public Release {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(planId, "planId");
        Objects.requireNonNull(status, "status");
        if (currentRevisionNo < 1) throw new IllegalArgumentException("发布清单修订号必须大于零");
        Objects.requireNonNull(requestKey, "requestKey");
        Objects.requireNonNull(createdBy, "createdBy");
        createdAt = utc(createdAt, "创建时间");
        Objects.requireNonNull(updatedBy, "updatedBy");
        updatedAt = utc(updatedAt, "更新时间");
        if (lockVersion < 0) throw new IllegalArgumentException("发布清单锁版本不能为负");
    }

    public static Release create(UUID workspaceId, UUID planId, UUID requestKey, UUID actorId, OffsetDateTime now) {
        return new Release(
                UUID.randomUUID(),
                workspaceId,
                planId,
                ReleaseStatus.DRAFT,
                1,
                requestKey,
                actorId,
                now,
                actorId,
                now,
                0L);
    }

    public Release revise(UUID actorId, OffsetDateTime now) {
        if (status != ReleaseStatus.DRAFT) {
            throw new ReleaseStateException("只有草稿发布清单可以追加修订；已锁定清单请新建清单");
        }
        return new Release(
                id,
                workspaceId,
                planId,
                status,
                currentRevisionNo + 1,
                requestKey,
                createdBy,
                createdAt,
                actorId,
                now,
                lockVersion + 1);
    }

    public Release lock(UUID actorId, OffsetDateTime now) {
        if (status != ReleaseStatus.DRAFT) throw new ReleaseStateException("只有草稿发布清单可以锁定");
        return next(ReleaseStatus.LOCKED, actorId, now);
    }

    public Release open(UUID actorId, OffsetDateTime now) {
        if (status != ReleaseStatus.LOCKED) throw new ReleaseStateException("只有已锁定发布清单可以开放");
        return next(ReleaseStatus.OPEN, actorId, now);
    }

    public Release close(UUID actorId, OffsetDateTime now) {
        if (status != ReleaseStatus.LOCKED && status != ReleaseStatus.OPEN) {
            throw new ReleaseStateException("只有已锁定或已开放发布清单可以关闭");
        }
        return next(ReleaseStatus.CLOSED, actorId, now);
    }

    public Release invalidate(UUID actorId, OffsetDateTime now) {
        if (status == ReleaseStatus.INVALIDATED) return this;
        return next(ReleaseStatus.INVALIDATED, actorId, now);
    }

    public boolean isAvailable() {
        return status == ReleaseStatus.OPEN;
    }

    private Release next(ReleaseStatus nextStatus, UUID actorId, OffsetDateTime now) {
        return new Release(
                id,
                workspaceId,
                planId,
                nextStatus,
                currentRevisionNo,
                requestKey,
                createdBy,
                createdAt,
                actorId,
                now,
                lockVersion + 1);
    }

    private static OffsetDateTime utc(OffsetDateTime value, String label) {
        if (value == null) throw new IllegalArgumentException(label + "不能为空");
        return value.withOffsetSameInstant(ZoneOffset.UTC);
    }
}
