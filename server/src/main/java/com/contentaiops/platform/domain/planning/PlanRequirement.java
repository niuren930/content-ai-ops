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

    public PlanRequirement revise(RequirementStatus nextStatus, UUID actorId, OffsetDateTime now) {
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
