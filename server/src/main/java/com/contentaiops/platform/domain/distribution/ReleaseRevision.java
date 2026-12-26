package com.contentaiops.platform.domain.distribution;

import com.contentaiops.platform.domain.asset.PublicationScope;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.UUID;

/** 不可变发布清单修订：冻结完整用途范围、使用窗口和开放领取窗口。 */
public record ReleaseRevision(
        UUID id,
        UUID workspaceId,
        UUID releaseId,
        int revisionNo,
        String title,
        String purpose,
        String audience,
        String channel,
        String region,
        String timezone,
        OffsetDateTime useFrom,
        OffsetDateTime useUntil,
        OffsetDateTime openFrom,
        OffsetDateTime openUntil,
        String note,
        UUID createdBy,
        OffsetDateTime createdAt) {

    /** 校验修订号、标题、IANA 时区与各时间窗口，整理说明文本并通过 {@link PublicationScope} 校验完整用途范围。 */
    public ReleaseRevision {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(releaseId, "releaseId");
        if (revisionNo < 1) throw new IllegalArgumentException("发布清单修订号必须大于零");
        title = required(title, 512, "清单标题");
        timezone = required(timezone, 64, "时区");
        // 校验时区可被 IANA 时区数据库识别
        try {
            ZoneId.of(timezone);
        } catch (java.time.DateTimeException exception) {
            throw new IllegalArgumentException("时区必须是有效的 IANA 时区名");
        }
        useFrom = utc(useFrom, "使用开始时间");
        useUntil = utc(useUntil, "使用结束时间");
        openFrom = utc(openFrom, "开放开始时间");
        openUntil = utc(openUntil, "开放结束时间");
        // 使用窗口与开放领取窗口均须左闭右开，且开放窗口不得超出使用窗口
        if (!useFrom.isBefore(useUntil)) throw new IllegalArgumentException("使用结束时间必须晚于开始时间");
        if (!openFrom.isBefore(openUntil)) throw new IllegalArgumentException("开放结束时间必须晚于开始时间");
        if (openUntil.isAfter(useUntil)) throw new IllegalArgumentException("开放结束时间不得晚于使用结束时间");
        note = note == null ? "" : note.trim();
        if (note.length() > 2000) throw new IllegalArgumentException("清单修订说明不能超过 2000 个字符");
        Objects.requireNonNull(createdBy, "createdBy");
        createdAt = utc(createdAt, "创建时间");
        // 复用发布范围校验用途、受众、渠道、地域和使用时间区间
        new PublicationScope(purpose, audience, channel, region, useFrom, useUntil);
    }

    /** 基于当前修订的用途、受众、渠道、地域和使用时间构造发布范围。 */
    public PublicationScope publicationScope() {
        return new PublicationScope(purpose, audience, channel, region, useFrom, useUntil);
    }

    /** 判断给定时刻是否处于开放领取窗口内（左闭右开），比较前统一转换为 UTC。 */
    public boolean openAt(OffsetDateTime now) {
        OffsetDateTime instant = now.withOffsetSameInstant(ZoneOffset.UTC);
        // 开放开始时间含当前时刻，开放结束时间不含
        return !instant.isBefore(openFrom) && instant.isBefore(openUntil);
    }

    /** 去除文本首尾空白，并校验其非空且不超过最大长度。 */
    private static String required(String value, int max, String label) {
        String normalized = value == null ? "" : value.trim();
        if (normalized.isEmpty() || normalized.length() > max) {
            throw new IllegalArgumentException(label + "不能为空且不能超过 " + max + " 个字符");
        }
        return normalized;
    }

    /** 校验时间非空并转换为 UTC 偏移。 */
    private static OffsetDateTime utc(OffsetDateTime value, String label) {
        if (value == null) throw new IllegalArgumentException(label + "不能为空");
        return value.withOffsetSameInstant(ZoneOffset.UTC);
    }
}
