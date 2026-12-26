package com.contentaiops.platform.domain.planning;

import com.contentaiops.platform.domain.asset.PublicationScope;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.UUID;

/** 内容准备计划聚合，配置修改只递增修订号并保留历史覆盖批次。 */
public record PreparationPlan(
        UUID id,
        UUID workspaceId,
        String title,
        String purpose,
        String audience,
        String channel,
        String region,
        String timezone,
        OffsetDateTime useFrom,
        OffsetDateTime useUntil,
        OffsetDateTime preparationDeadline,
        UUID ownerId,
        PlanStatus status,
        int revisionNo,
        UUID requestKey,
        UUID createdBy,
        OffsetDateTime createdAt,
        UUID updatedBy,
        OffsetDateTime updatedAt,
        long lockVersion) {

    /** 规范化并校验内容准备计划：校验用途取值、IANA 时区、使用与准备时间先后关系、修订号及锁版本。 */
    public PreparationPlan {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(workspaceId, "workspaceId");
        title = requireText(title, 512, "计划标题");
        purpose = requireScopeValue(purpose);
        audience = requireText(audience, 160, "目标受众");
        channel = requireText(channel, 160, "渠道");
        region = requireText(region, 160, "地域");
        timezone = requireZone(timezone);
        useFrom = utc(useFrom, "使用开始时间");
        useUntil = utc(useUntil, "使用结束时间");
        preparationDeadline = utc(preparationDeadline, "准备截止时间");
        // 使用窗口须正向，且准备截止不得晚于使用开始，保证内容在上线前完成准备
        if (!useFrom.isBefore(useUntil)) throw new IllegalArgumentException("使用结束时间必须晚于开始时间");
        if (preparationDeadline.isAfter(useFrom)) throw new IllegalArgumentException("准备截止时间不得晚于使用开始时间");
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(status, "status");
        // 修订号从 1 开始，每次修改配置递增
        if (revisionNo < 1) throw new IllegalArgumentException("计划修订号必须大于零");
        Objects.requireNonNull(requestKey, "requestKey");
        Objects.requireNonNull(createdBy, "createdBy");
        createdAt = utc(createdAt, "创建时间");
        Objects.requireNonNull(updatedBy, "updatedBy");
        updatedAt = utc(updatedAt, "更新时间");
        if (lockVersion < 0) throw new IllegalArgumentException("锁版本不能为负");
        // 复用发布范围校验，确保用途、受众、渠道、地域与使用窗口组合合法
        new PublicationScope(purpose, audience, channel, region, useFrom, useUntil);
    }

    /** 新建草稿计划：生成随机标识，初始状态为草稿、修订号为 1、锁版本为 0。 */
    public static PreparationPlan create(
            UUID workspaceId,
            String title,
            String purpose,
            String audience,
            String channel,
            String region,
            String timezone,
            OffsetDateTime useFrom,
            OffsetDateTime useUntil,
            OffsetDateTime preparationDeadline,
            UUID ownerId,
            UUID requestKey,
            UUID actorId,
            OffsetDateTime now) {
        return new PreparationPlan(
                UUID.randomUUID(),
                workspaceId,
                title,
                purpose,
                audience,
                channel,
                region,
                timezone,
                useFrom,
                useUntil,
                preparationDeadline,
                ownerId,
                PlanStatus.DRAFT,
                1,
                requestKey,
                actorId,
                now,
                actorId,
                now,
                0L);
    }

    /** 修改计划配置：已结束或已取消的计划不可修改，保留创建审计信息并递增修订号与锁版本，历史覆盖批次继续按旧修订保存。 */
    public PreparationPlan revise(
            String changedTitle,
            String changedPurpose,
            String changedAudience,
            String changedChannel,
            String changedRegion,
            String changedTimezone,
            OffsetDateTime changedUseFrom,
            OffsetDateTime changedUseUntil,
            OffsetDateTime changedPreparationDeadline,
            UUID changedOwnerId,
            UUID actorId,
            OffsetDateTime now) {
        // 终态计划禁止修改，避免回溯改变已归档配置
        if (status == PlanStatus.ENDED || status == PlanStatus.CANCELLED) {
            throw new PlanningStateException("已结束或已取消的计划不能修改");
        }
        return new PreparationPlan(
                id,
                workspaceId,
                changedTitle,
                changedPurpose,
                changedAudience,
                changedChannel,
                changedRegion,
                changedTimezone,
                changedUseFrom,
                changedUseUntil,
                changedPreparationDeadline,
                changedOwnerId,
                status,
                revisionNo + 1,
                requestKey,
                createdBy,
                createdAt,
                actorId,
                now,
                lockVersion + 1);
    }

    /** 启用计划：仅草稿状态可启用，要求至少存在一项有效需求且使用窗口尚未结束，状态变为生效。 */
    public PreparationPlan activate(OffsetDateTime now, int activeRequirementCount) {
        if (status != PlanStatus.DRAFT) throw new PlanningStateException("只有草稿计划可以启用");
        // 无有效需求时启用没有业务意义，必须先补充需求
        if (activeRequirementCount < 1) throw new PlanningStateException("至少需要一项有效需求才能启用计划");
        // 使用窗口已过期则不允许再启用
        if (!useUntil.isAfter(now)) throw new PlanningStateException("使用窗口已经结束，不能启用计划");
        return new PreparationPlan(
                id,
                workspaceId,
                title,
                purpose,
                audience,
                channel,
                region,
                timezone,
                useFrom,
                useUntil,
                preparationDeadline,
                ownerId,
                PlanStatus.ACTIVE,
                revisionNo,
                requestKey,
                createdBy,
                createdAt,
                updatedBy,
                now,
                lockVersion + 1);
    }

    /** 由计划配置的用途、受众、渠道、地域和使用窗口构造发布范围。 */
    public PublicationScope publicationScope() {
        return new PublicationScope(purpose, audience, channel, region, useFrom, useUntil);
    }

    /** 去除首尾空白并校验必填文本非空且长度不超过上限，返回规范化结果。 */
    private static String requireText(String value, int max, String label) {
        String normalized = value == null ? "" : value.trim();
        if (normalized.isEmpty() || normalized.length() > max) {
            throw new IllegalArgumentException(label + "不能为空且不能超过 " + max + " 个字符");
        }
        return normalized;
    }

    /** 规范化用途取值并限定为 INTERNAL、EXTERNAL、RESTRICTED 之一。 */
    private static String requireScopeValue(String value) {
        String normalized = requireText(value, 32, "用途").toUpperCase(java.util.Locale.ROOT);
        if (!java.util.Set.of("INTERNAL", "EXTERNAL", "RESTRICTED").contains(normalized)) {
            throw new IllegalArgumentException("用途必须为 INTERNAL、EXTERNAL 或 RESTRICTED");
        }
        return normalized;
    }

    /** 校验时区文本为有效的 IANA 时区名，返回去除空白后的原值。 */
    private static String requireZone(String value) {
        String normalized = requireText(value, 64, "时区");
        try {
            java.time.ZoneId.of(normalized);
        } catch (java.time.DateTimeException exception) {
            throw new IllegalArgumentException("时区必须是有效的 IANA 时区名");
        }
        return normalized;
    }

    /** 校验时间非空并统一转换为 UTC 时区，保持同一时刻不变。 */
    private static OffsetDateTime utc(OffsetDateTime value, String label) {
        if (value == null) throw new IllegalArgumentException(label + "不能为空");
        return value.withOffsetSameInstant(ZoneOffset.UTC);
    }
}
