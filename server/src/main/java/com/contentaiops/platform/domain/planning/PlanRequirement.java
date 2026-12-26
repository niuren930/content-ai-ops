package com.contentaiops.platform.domain.planning;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

/** 需求稳定身份，当前修订号指向只追加的需求修订快照。 */
public record PlanRequirement(
        UUID id,
        UUID workspaceId,
        UUID planId,
        String stableKey,
        int currentRevisionNo,
        RequirementStatus status,
        UUID createdBy,
        OffsetDateTime createdAt,
        UUID updatedBy,
        OffsetDateTime updatedAt,
        long lockVersion) {

    public static final String STABLE_KEY_PATTERN = "[A-Za-z0-9._-]{1,100}";

    /** 校验需求稳定身份：稳定键须符合编码规则，修订号至少为 1，各标识与时间字段非空。 */
    public PlanRequirement {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(planId, "planId");
        if (stableKey == null || !stableKey.matches(STABLE_KEY_PATTERN)) {
            throw new IllegalArgumentException("需求稳定键必须是 1 至 100 位字母、数字或 ._-");
        }
        if (currentRevisionNo < 1) throw new IllegalArgumentException("需求修订号必须大于零");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdBy, "createdBy");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedBy, "updatedBy");
        Objects.requireNonNull(updatedAt, "updatedAt");
    }

    /** 在计划下创建需求稳定身份：初始修订号为 1、状态为生效，锁版本为 0。 */
    public static PlanRequirement create(
            UUID workspaceId, UUID planId, String stableKey, UUID actorId, OffsetDateTime now) {
        return new PlanRequirement(
                UUID.randomUUID(),
                workspaceId,
                planId,
                stableKey,
                1,
                RequirementStatus.ACTIVE,
                actorId,
                now,
                actorId,
                now,
                0L);
    }

    /** 产生新修订：递增当前修订号和锁版本并更新需求状态，保留稳定键与创建审计信息；对应修订快照由调用方另行追加。 */
    public PlanRequirement revise(RequirementStatus nextStatus, UUID actorId, OffsetDateTime now) {
        // 重建需求身份：仅递增修订号与锁版本、更新状态和更新审计信息
        return new PlanRequirement(
                id,
                workspaceId,
                planId,
                stableKey,
                currentRevisionNo + 1,
                nextStatus,
                createdBy,
                createdAt,
                actorId,
                now,
                lockVersion + 1);
    }
}
