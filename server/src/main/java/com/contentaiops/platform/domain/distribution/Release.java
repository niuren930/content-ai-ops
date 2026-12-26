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

    /** 校验发布清单标识、状态与修订号，归一化 UTC 时间并确保锁版本非负。 */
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

    /** 创建草稿状态的发布清单，初始修订号为 1、锁版本为 0，创建人与更新人均为操作人。 */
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

    /**
     * 为草稿发布清单追加不可变修订，修订号与锁版本各加一，并记录操作人与更新时间。
     *
     * @throws ReleaseStateException 当前状态不是草稿
     */
    public Release revise(UUID actorId, OffsetDateTime now) {
        // 已锁定及之后状态不允许原地追加修订，只能新建发布清单
        if (status != ReleaseStatus.DRAFT) {
            throw new ReleaseStateException("只有草稿发布清单可以追加修订；已锁定清单请新建清单");
        }
        // 递增当前修订号，保留原业务标识与请求键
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

    /**
     * 锁定草稿发布清单，冻结当前修订内容，之后可录入并核验渠道回执。
     *
     * @throws ReleaseStateException 当前状态不是草稿
     */
    public Release lock(UUID actorId, OffsetDateTime now) {
        // 仅草稿可锁定，锁定后不可原地修改修订内容
        if (status != ReleaseStatus.DRAFT) throw new ReleaseStateException("只有草稿发布清单可以锁定");
        return next(ReleaseStatus.LOCKED, actorId, now);
    }

    /**
     * 开放已锁定发布清单，使目标受众可在开放窗口内领取。
     *
     * @throws ReleaseStateException 当前状态不是已锁定
     */
    public Release open(UUID actorId, OffsetDateTime now) {
        // 必须先锁定再开放，不能从草稿直接开放
        if (status != ReleaseStatus.LOCKED) throw new ReleaseStateException("只有已锁定发布清单可以开放");
        return next(ReleaseStatus.OPEN, actorId, now);
    }

    /**
     * 关闭已锁定或已开放的发布清单，关闭后不再允许新领取和下载。
     *
     * @throws ReleaseStateException 当前状态不是已锁定或已开放
     */
    public Release close(UUID actorId, OffsetDateTime now) {
        // 仅已锁定或已开放可关闭，草稿与已撤回状态不可直接关闭
        if (status != ReleaseStatus.LOCKED && status != ReleaseStatus.OPEN) {
            throw new ReleaseStateException("只有已锁定或已开放发布清单可以关闭");
        }
        return next(ReleaseStatus.CLOSED, actorId, now);
    }

    /** 撤回发布清单并置为失效状态；已撤回清单幂等返回自身。 */
    public Release invalidate(UUID actorId, OffsetDateTime now) {
        // 已撤回记录保持原状态、更新时间与锁版本不变
        if (status == ReleaseStatus.INVALIDATED) return this;
        return next(ReleaseStatus.INVALIDATED, actorId, now);
    }

    /** 当前清单是否处于开放可领取状态。 */
    public boolean isAvailable() {
        return status == ReleaseStatus.OPEN;
    }

    /** 不可变复制当前清单并切换目标状态，保留修订号与创建信息，记录操作人与时间并递增锁版本。 */
    private Release next(ReleaseStatus nextStatus, UUID actorId, OffsetDateTime now) {
        // 仅替换状态与更新审计字段，业务标识、创建信息和当前修订号保持不变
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

    /** 校验时间非空并转换为 UTC 偏移。 */
    private static OffsetDateTime utc(OffsetDateTime value, String label) {
        if (value == null) throw new IllegalArgumentException(label + "不能为空");
        return value.withOffsetSameInstant(ZoneOffset.UTC);
    }
}
